"""Single-GPU loopback gateway. Only one backend and one generation at a time."""
import asyncio
import base64
import io
import json
import hmac
import math
import os
import re
import secrets
import signal
import tempfile
import time
import traceback
from pathlib import Path
from aiohttp import ClientSession, ClientTimeout, ClientError, FormData, web
from PIL import Image
from imageio_ffmpeg import get_ffmpeg_exe

ROOT = Path.cwd()
VOICES = ('serena', 'vivian', 'uncle_fu', 'dylan', 'eric', 'ryan', 'aiden', 'ono_anna', 'sohee')
# Text-only GGUFs share the same GPU lock, private backend port and idle timer.
GGUF = {
    'deepseek-v4.1-distill-qwen-9b': ('DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-GGUF',
                                      'DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-Q4_K_M.gguf'),
    'gpt-oss-20b': ('gpt-oss-20b-GGUF', 'gpt-oss-20b-MXFP4.gguf'),
    'qwen3.8-27b': ('Qwen3.8-27B-GGUF', 'Qwen3.8-27B-UD-Q4_K_M.gguf'),
    'ministral-3-8b': ('Ministral-3-8B-Instruct-2512-GGUF', 'Ministral-3-8B-Instruct-2512-Q4_K_M.gguf'),
}
MODELS = {
    **{name: (folder, 'chat') for name, (folder, _) in GGUF.items()},
    'qwen3-tts': ('Qwen3-TTS-12Hz-1.7B-CustomVoice', 'tts'),
    'qwen3-vl-8b': ('Qwen3-VL-8B-Instruct-AWQ-4bit', 'chat'),
    'gemma3-4b': ('gemma-3-4b-it-int4-awq', 'chat'),
    'qwen3-vl-4b': ('Qwen3-VL-4B-Instruct-FP8', 'chat'),
    'deepseek-r1-8b': ('DeepSeek-R1-0528-Qwen3-8B-AWQ', 'chat'),
    'deepseek-r1-1.5b': ('DeepSeek-R1-Distill-Qwen-1.5B', 'chat'),
    'qwen3-embedding': ('Qwen3-Embedding-0.6B', 'embedding'),
    'z-image-turbo': ('Z-Image-Turbo', 'image'),
    'minimax-h3': ('MiniMax-H3', 'video'),
    'wan2.1-t2v': ('Wan2.1-T2V-1.3B-Diffusers', 'video'),
    'wan2.2-ti2v-5b': ('Wan2.2-TI2V-5B-Diffusers', 'video'),
}
BACK = 'http://127.0.0.1:18002'
KEY = secrets.token_hex(32)
AUTH = {'Authorization': 'Bearer ' + KEY}
TOKEN = os.environ.pop('TOKEN')
LOCK = asyncio.Lock()
proc = current = None
last = 0
jobs = {}


def ready(name):
    return (ROOT / 'models' / MODELS[name][0] / '.ready').is_file()


async def stop():
    global proc, current
    current = None
    if proc:
        try:
            os.killpg(proc.pid, signal.SIGTERM)
            await asyncio.wait_for(proc.wait(), 12)
        except (ProcessLookupError, asyncio.TimeoutError):
            pass
        try:
            os.killpg(proc.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        await proc.wait()
        proc = None
        await asyncio.sleep(1)


async def switch(name, client):
    global proc, current
    if current == name and proc and proc.returncode is None:
        return
    await stop()
    folder, kind = MODELS[name]
    args = [str(ROOT/'.venv/bin/vllm'), 'serve', str(ROOT/'models'/folder),
            '--host', '127.0.0.1', '--port', '18002', '--served-model-name', name]
    if name in GGUF:
        binary = ROOT / 'llama/llama-b13360/llama-server'
        args = [str(binary), '--model', str(ROOT/'models'/folder/GGUF[name][1]),
                '--host', '127.0.0.1', '--port', '18002', '--alias', name,
                '--ctx-size', '8192', '--parallel', '1', '--threads', '8',
                '--fit', 'on', '--fit-target', '2048', '--offline', '--no-webui']
    elif kind == 'tts':
        args += ['--omni', '--deploy-config', str(ROOT/'qwen3-tts.yaml')]
    elif kind in ('image','video'):
        args += ['--omni', '--enforce-eager', '--diffusion-offload-config', json.dumps(dict(mode='layer', components=['dit'] if kind=='image' else ['dit','text_encoder']))]
        if name == 'wan2.2-ti2v-5b':
            args += ['--vae-use-tiling', '--flow-shift', '5.0']
    else:
        args += ['--enforce-eager', '--max-model-len', '8192', '--max-num-seqs', '1',
                 '--gpu-memory-utilization', '0.62' if kind == 'chat' else '0.32',
                 '--disable-uvicorn-access-log', '--max-num-batched-tokens', '2048']
        if kind == 'embedding':
            args += ['--runner', 'pooling']
        if name=='gemma3-4b':
            args += ['--limit-mm-per-prompt', '{"image":4}', '--skip-mm-profiling']
        if name.startswith('qwen3-vl'):
            args += ['--limit-mm-per-prompt', '{"image":6,"video":1}', '--skip-mm-profiling']
    env = dict(os.environ, VLLM_API_KEY=KEY, PATH=str(ROOT/'.venv/bin')+':'+os.environ['PATH'])
    if name in GGUF:
        cuda = ROOT / 'llama/cudart-llama-b13360-bin-ubuntu-cuda-12.8-x64'
        env.update(LLAMA_API_KEY=KEY, LD_LIBRARY_PATH=f'{binary.parent}:{cuda}')
    with open(ROOT/'logs'/f'{name}.log','ab') as log:
        proc = await asyncio.create_subprocess_exec(*args, env=env, start_new_session=True,
                                                   stdout=log, stderr=log)
    for _ in range(360):
        if proc.returncode is not None:
            break
        try:
            async with client.get(BACK+'/v1/models',headers=AUTH,timeout=3) as resp:
                if resp.status == 200:
                    current = name
                    return
        except (ClientError, asyncio.TimeoutError):
            pass
        await asyncio.sleep(1)
    exit_code = proc.returncode
    await stop()
    if kind == 'video':
        if exit_code is None:
            raise VideoFailure('video_model_start_timeout')
        raise VideoFailure('video_model_start_failed', exit_code=exit_code)
    raise web.HTTPServiceUnavailable(text='Model failed to start. See local model log.')


def signature(path, expires):
    return hmac.digest(TOKEN.encode(), f'{path}:{expires}'.encode(), 'sha256').hex()


@web.middleware
async def auth(req, handler):
    if req.path.endswith('/content') and req.match_info.get('id'):
        expires=req.query.get('expires','')
        if (expires.isascii() and expires.isdigit() and len(expires)<=11 and int(expires)>time.time()
                and secrets.compare_digest(req.query.get('sig','').encode(), signature(req.path, expires).encode())):
            return await handler(req)
    if not secrets.compare_digest(req.headers.get('Authorization','').encode(), ('Bearer '+TOKEN).encode()):
        raise web.HTTPUnauthorized()
    return await handler(req)


async def models(req):
    return web.json_response({'object':'list','data':[
        {'id':n,'object':'model','owned_by':'local','created':0,'kind':k}
        for n,(_,k) in MODELS.items() if ready(n)]})


async def infer(req):
    global last
    try:
        data = await req.json()
    except (ValueError, UnicodeError):
        raise web.HTTPBadRequest(text='Send a JSON request body')
    if not isinstance(data,dict) or not isinstance(data.get('model'),str):
        raise web.HTTPBadRequest()
    name = data.get('model')
    kind = {'/v1/chat/completions':'chat','/v1/embeddings':'embedding',
            '/v1/images/generations':'image','/v1/videos':'video','/v1/audio/speech':'tts'}[req.path]
    if name not in MODELS or not ready(name) or MODELS[name][1] != kind:
        raise web.HTTPBadRequest(text='Model unavailable for this endpoint')
    if kind == 'tts':
        data = speech_payload(data)
    if kind == 'chat':
        if not isinstance(data.get('messages'),list) or not all(isinstance(m,dict) for m in data['messages']):
            raise web.HTTPBadRequest(text='Expected messages')
        for msg in data['messages']:
            parts = msg.get('content')
            if isinstance(parts,list):
                for part in parts:
                    if not isinstance(part, dict):
                        raise web.HTTPBadRequest()
                    typ = part.get('type')
                    if name in GGUF and typ != 'text':
                        raise web.HTTPBadRequest(text='This model supports text only')
                    if typ != 'text' and (typ not in ['image_url','video_url'] or
                            not isinstance(part.get(typ),dict) or not str(part[typ].get('url','')).startswith('data:')):
                        raise web.HTTPBadRequest(text='Use inline data URLs for private media')
    if kind in ('image','video') and (not isinstance(data.get('prompt'),str) or not data['prompt'].strip() or len(data['prompt'])>4000):
        raise web.HTTPBadRequest(text='A prompt of up to 4000 characters is required')
    if kind == 'video':
        return enqueue(data, req.headers.get('X-AgentStart-Video-Task-Id', ''))
    if kind == 'image':
        data = image_payload(data)
    async with LOCK:
        try:
            client=req.app['client']
            await switch(name,client)
            async with client.post(BACK+req.path,json=data,headers=AUTH) as r:
                response=web.StreamResponse(status=r.status,headers={'Content-Type':r.headers.get('Content-Type','application/json')})
                await response.prepare(req)
                async for chunk in r.content.iter_any():
                    await response.write(chunk)
                await response.write_eof()
                return response
        finally:
            last=time.monotonic()


async def cleanup(app):
    app['client']=ClientSession(timeout=ClientTimeout(total=1200))
    async def idle():
        while True:
            await asyncio.sleep(15)
            if proc and not LOCK.locked() and time.monotonic()-last > 240:
                async with LOCK:
                    await stop()
    task=asyncio.create_task(idle())
    yield
    task.cancel()
    await stop()
    await app['client'].close()


def speech_payload(data):
    text = data.get('input')
    voice = str(data.get('voice', 'serena')).lower()
    fmt = data.get('response_format', 'mp3')
    speed = data.get('speed', 1.0)
    if not isinstance(text, str) or not text.strip() or len(text) > 800:
        raise web.HTTPBadRequest(text='Provide 1 to 800 characters of text')
    if voice not in VOICES or fmt not in ('wav', 'mp3'):
        raise web.HTTPBadRequest(text='Use wav or mp3 and one of: ' + ', '.join(VOICES))
    if type(speed) not in (int, float) or not 0.5 <= speed <= 1.5:
        raise web.HTTPBadRequest(text='Use a speed from 0.5 to 1.5')
    return dict(model=data['model'], input=text, voice=voice, response_format=fmt,
                language=data.get('language', 'Auto'), task_type='CustomVoice',
                instructions=data.get('instructions', ''), speed=speed)


def image_payload(data):
    size=data.get('size','512x512')
    if size not in ('256x256','512x512','768x768','1024x1024','768x512','512x768') or data.get('n',1)!=1:
        raise web.HTTPBadRequest(text='Use one image at a supported size')
    return dict(model=data['model'],prompt=data['prompt'],size=size,n=1,
                num_inference_steps=9,guidance_scale=0.0,response_format='b64_json')


def video_payload(data):
    ti2v = data['model'] == 'wan2.2-ti2v-5b'
    size = data.get('size', '576x320' if ti2v else '480x320')
    seconds = str(data.get('seconds', 2))
    sizes = ('320x576', '576x320', '416x416', '384x512', '512x384') if ti2v else (
        '320x192', '480x320', '640x352', '832x480')
    if size not in sizes or seconds not in {str(n) for n in range(1, 11 if ti2v else 6)}:
        raise web.HTTPBadRequest(text='Unsupported duration or size for this video model')
    if data['model'] == 'minimax-h3':
        if 'input_reference' in data or '\0' in data['prompt'] or '<lora:' in data['prompt'].lower():
            raise web.HTTPBadRequest(text='MiniMax H3 expects plain text')
        return size, seconds, data['prompt']
    frame = None
    if 'input_reference' in data:
        reference = data['input_reference']
        if not ti2v or not isinstance(reference, str) or not reference.startswith((
                'data:image/png;base64,', 'data:image/jpeg;base64,', 'data:image/webp;base64,')):
            raise web.HTTPBadRequest(text='Use an inline first frame with Wan2.2 TI2V')
        try:
            frame = base64.b64decode(reference.split(',', 1)[1], validate=True)
            if len(frame) > 5 * 1024 * 1024:
                raise ValueError()
            with Image.open(io.BytesIO(frame), formats=('PNG', 'JPEG', 'WEBP')) as img:
                width, height = img.size
                if width * height > 25_000_000 or not 0.25 <= width / height <= 4:
                    raise ValueError()
                mime = Image.MIME[img.format]
                img.verify()
            # Keep the uploaded frame's aspect ratio on the 32-pixel latent grid.
            scale = math.sqrt(384 / (width * height))
            size = f'{round(width * scale) * 32}x{round(height * scale) * 32}'
        except (ValueError, OSError, Image.DecompressionBombError, SyntaxError, IndexError):
            raise web.HTTPBadRequest(text='Invalid first frame') from None
    # Limit the temporal context to 81 frames for longer videos, using the GPU budget for spatial detail.
    fps = 8 if ti2v and int(seconds) > 5 else 16
    params = dict(model=data['model'], prompt=data['prompt'], size=size,
                  num_frames=str(int(seconds) * fps + 1), fps=str(fps),
                  num_inference_steps='25', guidance_scale='5')
    if ti2v:
        params['negative_prompt'] = '过曝，色彩失真，闪烁，画面撕裂，模糊，水波纹，扭曲，畸形，多余的肢体，人物变形，镜头突变，低质量，马赛克'
    payload = FormData(params)
    if frame is not None:
        payload.add_field('input_reference', frame, filename='frame.' + mime.split('/')[1], content_type=mime)
    return size, seconds, payload


class VideoFailure(Exception):
    def __init__(self, code, **numbers):
        super().__init__(code)
        self.code = code
        self.numbers = numbers


def video_log(info, event, **fields):
    # Never log a request, URL, signed response, raw exception message or model output.
    record = {k: info[k] for k in ('id', 'task_id', 'model', 'operation', 'size', 'seconds',
                                   'prompt_url_without_frame') if k in info}
    print(json.dumps(dict(record, event=event, **fields), ensure_ascii=False), flush=True)


def model_log_offset(path):
    try:
        return path.stat().st_size
    except OSError:
        return 0


def model_failure(path, offset):
    """Only inspect bytes appended under the single-GPU lock by this job."""
    try:
        with path.open('rb') as stream:
            end = stream.seek(0, os.SEEK_END)
            stream.seek(max(offset, end - 131072))
            tail = stream.read(131072).decode(errors='replace')
    except OSError:
        return None
    # Accept exception lines, not arbitrary text echoed while parsing a prompt.
    for line in reversed(tail.splitlines()):
        if not re.search(r'(?:OutOfMemoryError|RuntimeError): (?:Orchestrator initialization failed: )?CUDA out of memory', line):
            continue
        values = {}
        for key, pattern in [('requested_mib', r'Tried to allocate (\d+(?:\.\d+)?) (MiB|GiB)'),
                             ('free_mib', r'of which (\d+(?:\.\d+)?) (MiB|GiB) is free')]:
            match = re.search(pattern, line)
            if match and len(match[1]) <= 12:
                values[key] = round(float(match[1]) * (1024 if match[2] == 'GiB' else 1))
        return VideoFailure('video_gpu_out_of_memory', **values)
    return None


def diagnose_video(exc, stage, log, offset):
    issue = exc if isinstance(exc, VideoFailure) else None
    if stage in ('model_start', 'inference'):
        backend = model_failure(log, offset)
        if backend:
            if issue:
                backend.numbers.update(issue.numbers)
            issue = backend
    if issue is None:
        if isinstance(exc, asyncio.TimeoutError):
            code = 'video_model_start_timeout' if stage == 'model_start' else 'video_inference_timeout'
        elif isinstance(exc, OSError) and exc.errno == 28:
            code = 'video_disk_full'
        else:
            code = {'model_start': 'video_model_start_failed', 'inference': 'video_inference_failed',
                    'encode': 'video_encode_failed', 'write': 'video_write_failed'}.get(stage, 'video_generation_failed')
        issue = VideoFailure(code)
    return issue.code, dict(stage=stage, **issue.numbers)


def enqueue(data, task_id=''):
    if len(jobs)>=3:
        raise web.HTTPTooManyRequests()
    size, seconds, payload = video_payload(data)
    ident='video_'+secrets.token_hex(16)
    info=dict(id=ident,status='queued',model=data['model'],size=size,seconds=seconds,created_at=int(time.time()))
    if re.fullmatch(r'[0-9]{1,32}', task_id):
        info['task_id'] = task_id
    info['operation'] = 'IMAGE_TO_VIDEO' if 'input_reference' in data else 'TEXT_TO_VIDEO'
    info['prompt_url_without_frame'] = 'input_reference' not in data and bool(re.search(r'https?://', data['prompt'], re.I))
    save(info)
    video_log(info, 'video_queued')
    jobs[ident]=asyncio.create_task(render(info,payload))
    return web.json_response(info,status=202)


def save(info):
    path=ROOT/'outputs'/(info['id']+'.json')
    tmp=path.with_suffix('.tmp')
    tmp.write_text(json.dumps(info))
    tmp.replace(path)


async def finalize_video(raw, target, seconds):
    # vLLM can put the MP4 index at EOF. Reading such a file requires a seekable input.
    count = int(seconds) * 16
    with tempfile.TemporaryDirectory(dir=target.parent) as folder:
        source, output = Path(folder)/'input.mp4', Path(folder)/'clip.mp4'
        source.write_bytes(raw)
        # Longer shots are generated at 8 fps. Interpolate adjacent frames for 16 fps playback.
        filters = 'setpts=N/(8*TB),framerate=fps=16' if int(seconds) > 5 else 'setpts=N/(16*TB)'
        clip = await asyncio.create_subprocess_exec(
            get_ffmpeg_exe(), '-nostdin', '-loglevel', 'error', '-xerror', '-progress', 'pipe:1',
            '-i', str(source), '-map', '0:v:0', '-frames:v', str(count),
            '-vf', filters, '-r', '16', '-c:v', 'libx264', '-preset', 'fast',
            '-crf', '15', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', str(output),
            stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        progress, stderr = await clip.communicate()
        frames = [int(line.split(b'=')[1]) for line in progress.splitlines() if line.startswith(b'frame=')]
        if clip.returncode:
            code = 'video_encode_failed'
            if b'No space left on device' in stderr:
                code = 'video_disk_full'
            elif b'moov atom not found' in stderr or b'Invalid data found' in stderr:
                code = 'video_invalid_mp4'
            raise VideoFailure(code, exit_code=clip.returncode)
        if not frames or frames[-1] != count or output.stat().st_size < 1024:
            raise VideoFailure('video_incomplete', expected_frames=count, actual_frames=frames[-1] if frames else 0)
        output.replace(target)


def validate_h3(path, duration, size):
    import av
    with av.open(str(path)) as media:
        if not media.streams.audio or not media.streams.video:
            raise VideoFailure('video_incomplete')
        track = media.streams.video[0]
        if (track.frames != 24 * int(duration) or f'{track.codec_context.width}x{track.codec_context.height}' != size
                or media.streams.audio[0].frames < 1):
            raise VideoFailure('video_incomplete', expected_frames=24 * int(duration), actual_frames=track.frames)


async def render_h3(info, prompt):
    models = ROOT / 'models' / 'MiniMax-H3'
    width, height = info['size'].split('x')
    duration = str(info['seconds'])
    # Native frames follow 5 + 17k. Trim the audio and video together to exact seconds.
    frames = 5 + 17 * math.ceil((24 * int(duration) - 5) / 17)

    async def run(args, code, timeout, env=None):
        child = await asyncio.create_subprocess_exec(
            *args, cwd=work, env=env, stdin=asyncio.subprocess.DEVNULL,
            stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.DEVNULL)
        try:
            if await asyncio.wait_for(child.wait(), timeout):
                raise VideoFailure(code, exit_code=child.returncode)
        finally:
            if child.returncode is None:
                child.kill()
                await child.wait()

    with tempfile.TemporaryDirectory(dir=ROOT / 'outputs') as work:
        folder = Path(work)
        (folder / 'prompt.txt').write_text(prompt, encoding='utf-8')
        cli = (ROOT / 'h3-runtime' / 'sd-cli').resolve(strict=True)
        env = dict(os.environ, LD_LIBRARY_PATH=str(cli.parent) + ':' + os.environ.get('LD_LIBRARY_PATH', '/usr/local/cuda/lib64'))
        await run([cli, '-M', 'vid_gen',
                   '--diffusion-model', models / 'minimax_h3_fl2va_pruned-Q4_K_M.gguf',
                   '--llm', models / 'qwen3vl_32b_minimax_h3-Q4_K_M.gguf',
                   '--vae', models / 'minimax_h3_video_vae_int8_convrot.safetensors',
                   '--audio-vae', models / 'minimax_h3_audio_vae_fp32.safetensors',
                   '--sampling-method', 'euler', '--cfg-scale', '1', '--max-vram', '10',
                   '-W', width, '-H', height, '--video-frames', str(frames), '--fps', '24',
                   '--prompt-file', 'prompt.txt', '-o', 'h3.avi'], 'video_inference_failed', 3600, env)
        await run([get_ffmpeg_exe(), '-nostdin', '-xerror', '-i', 'h3.avi',
                   '-map', '0:v:0', '-map', '0:a:0', '-t', duration, '-c:v', 'libx264',
                   '-pix_fmt', 'yuv420p', '-crf', '17', '-c:a', 'aac', '-movflags', '+faststart',
                   'result.mp4'], 'video_encode_failed', 120)
        output = folder / 'result.mp4'
        await asyncio.to_thread(validate_h3, output, duration, info['size'])
        output.replace(ROOT / 'outputs' / (info['id'] + '.mp4'))


async def render(info,payload):
    global last
    ident=info['id']
    stage = 'queue'
    log = ROOT/'logs'/(info['model']+'.log')
    offset = 0
    started = time.monotonic()
    try:
        async with LOCK:
            info['status']='in_progress'
            save(info)
            stage = 'model_start'
            offset = model_log_offset(log)
            client=app['client']
            video_log(info, 'video_started', stage=stage)
            if info['model'] == 'minimax-h3':
                await stop()
                stage = 'inference'
                await render_h3(info, payload)
            else:
                await switch(info['model'],client)
                stage = 'inference'
                async with client.post(BACK+'/v1/videos/sync',data=payload,headers=AUTH) as resp:
                    if resp.status != 200:
                        raise VideoFailure('video_inference_http', http_status=resp.status)
                    raw=await resp.read()
                    if raw[4:8]!=b'ftyp':
                        raise VideoFailure('video_invalid_mp4')
                    stage = 'write'
                    target = ROOT/'outputs'/(ident+'.mp4')
                    if info['model'] == 'wan2.2-ti2v-5b':
                        stage = 'encode'
                        await finalize_video(raw, target, info['seconds'])
                    else:
                        target.write_bytes(raw)
            info.update(status='completed',url=os.environ['BASE_URL']+'/videos/'+ident+'/content')
            video_log(info, 'video_completed', elapsed_ms=round((time.monotonic()-started)*1000))
    except Exception as exc:
        code, diagnostic = diagnose_video(exc, stage, log, offset)
        info.update(status='failed', error=code, diagnostic=diagnostic)
        frames = [f'{Path(f.filename).name}:{f.name}:{f.lineno}' for f in traceback.extract_tb(exc.__traceback__)[-6:]]
        video_log(info, 'video_failed', error=code, diagnostic=diagnostic, exception=type(exc).__name__,
                  frames=frames, model_log=log.name, log_start=offset, log_end=model_log_offset(log),
                  elapsed_ms=round((time.monotonic()-started)*1000))
    finally:
        last=time.monotonic()
        try:
            save(info)
        finally:
            jobs.pop(ident,None)


async def video(req):
    ident=req.match_info['id']
    path=ROOT/'outputs'/(ident+'.json')
    if not path.exists():
        raise web.HTTPNotFound()
    info=json.loads(path.read_text())
    if info['status'] in ('queued','in_progress') and ident not in jobs:
        info.update(status='failed',error='service_restarted',diagnostic={'stage':'recovery'})
        save(info)
        video_log(info,'video_failed',error=info['error'],diagnostic=info['diagnostic'])
    if req.path.endswith('/content'):
        if info['status']!='completed':
            raise web.HTTPNotFound()
        return web.FileResponse(path.with_suffix('.mp4'))
    if info['status']=='completed':
        expires=int(time.time())+3600
        sig=signature(req.path+'/content',expires)
        info['url']+=f'?expires={expires}&sig={sig}'
    return web.json_response(info)


app=web.Application(middlewares=[auth],client_max_size=32*1024**2)
app.cleanup_ctx.append(cleanup)
app.router.add_get('/v1/models',models)
for path in ('chat/completions','embeddings','images/generations','videos','audio/speech'):
    app.router.add_post('/v1/'+path,infer)
app.router.add_get('/v1/videos/{id:video_[0-9a-f]+}',video)
app.router.add_get('/v1/videos/{id:video_[0-9a-f]+}/content',video)
if __name__ == '__main__':
    web.run_app(app,host='127.0.0.1',port=18001,access_log=None)
