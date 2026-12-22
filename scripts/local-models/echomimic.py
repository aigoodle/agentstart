"""Offline EchoMimic V3 Flash worker. The Java plugin supplies one job via stdin."""
import base64
import fcntl
import io
import json
import math
import os
from pathlib import Path
import subprocess
import sys
import time

from avatar import FFMPEG, ROOT, speech

ECHO = ROOT / "echo"
WEIGHTS = ECHO / "weights"
WAN = WEIGHTS / "wan"
FLASH = WEIGHTS / "flash/echomimicv3-flash-pro"
FPS = 25
os.environ.update(HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1",
                  TOKENIZERS_PARALLELISM="false", PYTORCH_ALLOC_CONF="expandable_segments:True")
sys.path.insert(0, str(ECHO / "repo"))


def windows(frames):
    # Wan encodes 1 + 4n frames. Share the reference frame across adjacent windows.
    blocks = math.ceil((frames - 1) / 4)
    count = math.ceil(blocks / 20)
    for i in range(count):
        start = 4 * (blocks * i // count)
        end = 4 * (blocks * (i + 1) // count)
        yield start, end + 1


def audio_features(wav, frames):
    import numpy as np
    import pyloudnorm as pyln
    import torch
    from transformers import Wav2Vec2FeatureExtractor
    from src.wav2vec2 import Wav2Vec2Model

    encoder = Wav2Vec2Model.from_pretrained(WEIGHTS / "audio", local_files_only=True).eval()
    extractor = Wav2Vec2FeatureExtractor.from_pretrained(WEIGHTS / "audio", local_files_only=True)
    level = pyln.Meter(16000).integrated_loudness(wav)
    if math.isfinite(level) and abs(level) < 100:
        wav = pyln.normalize.loudness(wav, level, -23)
    samples = np.pad(wav, (0, frames * 640 - len(wav)))
    inputs = extractor(samples, sampling_rate=16000, return_tensors="pt").input_values
    hidden = encoder(inputs, seq_len=frames, output_hidden_states=True).hidden_states
    features = torch.stack(hidden[1:], dim=2)
    indices = torch.arange(frames)[:, None] + torch.arange(-2, 3)
    return features[:, indices.clamp(0, frames - 1)].to(torch.bfloat16)


def pipeline(prompt):
    import torch
    from accelerate import init_empty_weights
    from omegaconf import OmegaConf
    from safetensors.torch import load_file
    from transformers import AutoTokenizer
    from src.fm_solvers_unipc import FlowUniPCMultistepScheduler
    from src.pipeline_wan_fun_inpaint_audio_2512 import WanFunInpaintAudioPipeline
    from src.utils import filter_kwargs
    from src.wan_image_encoder import CLIPModel
    from src.wan_text_encoder import WanT5EncoderModel
    from src.wan_transformer3d_audio_2512 import WanTransformerAudioMask3DModel
    from src.wan_vae import AutoencoderKLWan

    def state(name):
        return torch.load(WAN / name, weights_only=True, map_location="cpu", mmap=True)

    config = OmegaConf.to_container(OmegaConf.load(ECHO / "repo/config/config.yaml"))
    tokenizer = AutoTokenizer.from_pretrained(WAN / "google/umt5-xxl", local_files_only=True)
    with init_empty_weights():
        text = WanT5EncoderModel(**filter_kwargs(WanT5EncoderModel, config["text_encoder_kwargs"]))
        vae = AutoencoderKLWan(**filter_kwargs(AutoencoderKLWan, config["vae_kwargs"]))
        transformer = WanTransformerAudioMask3DModel.from_config(json.loads((FLASH / "config.json").read_text()))

    # Encode once, staging one of the 24 T5 blocks at a time on the 16 GiB GPU.
    text.load_state_dict(state(config["text_encoder_kwargs"]["text_encoder_subpath"]), assign=True)
    text.eval()
    ids = tokenizer(prompt, truncation=True, max_length=512, return_tensors="pt").input_ids
    context = text.token_embedding(ids).cuda()
    for block in text.blocks:
        context = block.cuda()(context)
        block.to("meta")
    context = text.norm.cuda()(context)
    text.to("meta")
    torch.cuda.empty_cache()

    transformer.load_state_dict(load_file(FLASH / "diffusion_pytorch_model.safetensors"), assign=True)
    transformer.eval().to("cuda", torch.bfloat16)
    vae.model.load_state_dict(state(config["vae_kwargs"]["vae_subpath"]), assign=True)
    vae.eval().to("cuda", torch.bfloat16)
    clip = CLIPModel()
    clip.model.load_state_dict(state(config["image_encoder_kwargs"]["image_encoder_subpath"]), assign=True)
    del clip.model.textual  # Only the visual branch is used.
    clip.eval().to("cuda", torch.bfloat16)
    params = dict(config["scheduler_kwargs"], shift=1)
    scheduler = FlowUniPCMultistepScheduler(**filter_kwargs(FlowUniPCMultistepScheduler, params))

    class FlashPipeline(WanFunInpaintAudioPipeline):
        @property
        def _execution_device(self):
            return self.transformer.device

    return FlashPipeline(tokenizer, text, vae, transformer, clip, scheduler), context


def render(job, data):
    import numpy as np
    import cv2
    import soundfile as sf
    from scipy.signal import resample_poly
    from PIL import Image, ImageOps

    audio = job / "voice.wav"
    if "audio" in data:
        audio.write_bytes(base64.b64decode(data["audio"], validate=True))
    else:
        speech(job, data)
    samples, rate = sf.read(audio, dtype="float32")
    if samples.ndim != 1 or not 3 <= len(samples) / rate <= 15:
        raise ValueError("invalid local audio")
    frames = math.ceil(len(samples) * FPS / rate)
    spans = list(windows(frames))
    Image.MAX_IMAGE_PIXELS = 25_000_000
    with Image.open(io.BytesIO(base64.b64decode(data["portrait"], validate=True))) as src:
        image = ImageOps.exif_transpose(src).convert("RGB")
    scale = min(1, 768 / max(image.size), 576 / math.sqrt(image.width * image.height))
    width, height = [max(16, round(dim * scale / 16) * 16) for dim in image.size]

    import torch
    from src.utils import get_image_to_video_latent2
    # The local vLLM planner can keep its GPU allocation until its idle timeout.
    deadline = time.monotonic() + 330
    while torch.cuda.mem_get_info()[0] < 9 * 1024**3:
        if time.monotonic() >= deadline:
            raise RuntimeError("insufficient free VRAM for EchoMimic")
        time.sleep(4)

    with torch.inference_mode():
        features = audio_features(resample_poly(samples, 16000, rate), spans[-1][1])
        pipe, context = pipeline(data["prompt"])
        generator = torch.Generator(device="cuda").manual_seed(43)
        raw = job / "frames.rgb"
        with raw.open("wb") as output:
            for start, end in spans:
                video, mask, clip = get_image_to_video_latent2(image, None, end-start, [height, width])
                result = pipe(prompt_embeds=context, negative_prompt_embeds=torch.zeros_like(context),
                              audio_embeds=features[:, start:end].cuda(), height=height, width=width,
                              num_frames=end-start, generator=generator, audio_guidance_scale=3.,
                              num_inference_steps=8, video=video, mask_video=mask, clip_image=clip,
                              neg_steps=0, shift=5).videos
                rgb = result[0].permute(1, 2, 3, 0).mul(255).round().byte().numpy()
                if len(rgb) != end - start:
                    raise ValueError("unexpected EchoMimic frame count")
                image = Image.fromarray(rgb[-1])
                chunk = np.ascontiguousarray(rgb[int(start != 0):frames-start])
                if data.get("watermark", True):
                    for frame in chunk:
                        for color, thickness in [((35, 35, 35), 4), ((245, 245, 245), 2)]:
                            cv2.putText(frame, "AI", (12, 29), cv2.FONT_HERSHEY_SIMPLEX,
                                        .65, color, thickness, cv2.LINE_AA)
                chunk.tofile(output)
        print("EchoMimic peak MiB", torch.cuda.max_memory_allocated() // 2**20, flush=True)
    if raw.stat().st_size != frames * width * height * 3:
        raise ValueError("incomplete video")
    subprocess.run([FFMPEG, "-nostdin", "-loglevel", "error", "-y", "-f", "rawvideo",
                    "-pixel_format", "rgb24", "-video_size", f"{width}x{height}", "-framerate", str(FPS),
                    "-i", raw, "-i", audio, "-map", "0:v", "-map", "1:a",
                    "-c:v", "libx264", "-crf", "17", "-pix_fmt", "yuv420p", "-c:a", "aac",
                    "-movflags", "+faststart", job / "ready.mp4"], timeout=90, check=True)
    raw.unlink()
    (job / "ready.mp4").replace(job / "result.mp4")


if __name__ == "__main__":
    os.umask(0o077)
    job = Path(sys.argv[1]).resolve(strict=True)
    data = json.load(sys.stdin)
    with (ROOT / "gpu.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        render(job, data)
