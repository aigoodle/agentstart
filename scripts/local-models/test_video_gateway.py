"""Run with the Omni venv. These checks do not start the backend or use the GPU."""
import base64
import asyncio
import io
import json
from contextlib import redirect_stdout
import os
import subprocess
import tempfile
from pathlib import Path
import unittest
from unittest.mock import MagicMock, patch

from aiohttp import web
from PIL import Image

with patch.dict(os.environ, TOKEN="local-test"):
    import gateway
    from gateway import video_payload, finalize_video, get_ffmpeg_exe


class VideoGatewayTest(unittest.TestCase):
    def setUp(self):
        self.request = dict(model="wan2.2-ti2v-5b", prompt="镜头推进", seconds=10)
        buf = io.BytesIO()
        Image.new("RGB", (720, 1280)).save(buf, format="JPEG")
        self.frame = "data:image/jpeg;base64," + base64.b64encode(buf.getvalue()).decode()

    def test_h3_text_video(self):
        request = dict(model="minimax-h3", prompt="湖面上的帆船")
        self.assertEqual(video_payload(request), ("480x320", "2", request["prompt"]))
        for options in (dict(input_reference=self.frame), dict(seconds=6), dict(size="1920x1080")):
            with self.assertRaises(web.HTTPBadRequest):
                video_payload(dict(request, **options))

    def test_h3_mux_validation(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "clip.mp4"
            subprocess.run([get_ffmpeg_exe(), "-loglevel", "error", "-f", "lavfi", "-i",
                            "testsrc2=s=320x192:r=24:d=1", "-f", "lavfi", "-i",
                            "sine=duration=1", "-c:v", "libx264", "-c:a", "aac", str(path)], check=True)
            gateway.validate_h3(path, "1", "320x192")
            with self.assertRaises(gateway.VideoFailure):
                gateway.validate_h3(path, "2", "320x192")

    def test_first_frame_uses_image_aspect_ratio(self):
        size, seconds, payload = video_payload(dict(self.request, input_reference=self.frame))
        self.assertEqual((size, seconds), ("480x832", "10"))
        self.assertTrue(payload.is_multipart)

    def test_text_and_legacy_models(self):
        size, _, payload = video_payload(self.request)
        self.assertFalse(payload.is_multipart)
        self.assertEqual(size, "576x320")
        old = dict(self.request, model="wan2.1-t2v", seconds=2)
        self.assertEqual(video_payload(old)[0], "480x320")
        with self.assertRaises(web.HTTPBadRequest):
            video_payload(dict(old, input_reference=self.frame))
        with self.assertRaises(web.HTTPBadRequest):
            video_payload(dict(old, seconds=10))

    def test_invalid_frame_and_duration(self):
        for changes in ({"seconds": 11}, {"seconds": 0}, {"input_reference": "https://example.org/frame.jpg"},
                        {"input_reference": "data:image/png;base64,AAAA"}):
            with self.subTest(changes=changes), self.assertRaises(web.HTTPBadRequest):
                video_payload({**self.request, **changes})

    def test_mp4_with_trailing_index_and_incomplete_output(self):
        with tempfile.TemporaryDirectory() as folder:
            src = Path(folder) / "untrimmed.mp4"
            dst = Path(folder) / "output.mp4"
            subprocess.run([get_ffmpeg_exe(), "-loglevel", "error", "-f", "lavfi", "-i",
                            "testsrc2=size=96x64:rate=16", "-frames:v", "17", "-c:v", "libx264", str(src)], check=True)
            raw = src.read_bytes()
            self.assertGreater(raw.index(b"moov"), raw.index(b"mdat"))
            with self.assertRaisesRegex(gateway.VideoFailure, 'video_incomplete'):
                asyncio.run(finalize_video(raw, dst, 2))
            self.assertFalse(dst.exists())
            asyncio.run(finalize_video(raw, dst, 1))
            self.assertGreater(dst.stat().st_size, 1024)
            long_src = Path(folder) / "long.mp4"
            subprocess.run([get_ffmpeg_exe(), "-loglevel", "error", "-f", "lavfi", "-i",
                            "testsrc2=size=96x64:rate=8", "-frames:v", "81", "-c:v", "libx264", str(long_src)], check=True)
            asyncio.run(finalize_video(long_src.read_bytes(), dst, 10))
            self.assertGreater(dst.stat().st_size, 1024)


class VideoFailureTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root/'outputs').mkdir()
        (self.root/'logs').mkdir()
        self.model = 'wan2.2-ti2v-5b'
        self.log = self.root/'logs'/f'{self.model}.log'
        self.oom = ('[rank0]: RuntimeError: Orchestrator initialization failed: CUDA out of memory. '
                    'Tried to allocate 54.00 MiB. GPU 0 has a total capacity of 15.54 GiB '
                    'of which 104.00 MiB is free. private-token\n')
        self.client = MagicMock()
        self.enterContext(patch.object(gateway, 'ROOT', self.root))
        self.enterContext(patch.object(gateway, 'app', {'client': self.client}))
        self.enterContext(patch.object(gateway, 'jobs', {}))
        self.enterContext(patch.object(gateway, 'LOCK', asyncio.Lock()))
        self.logs = io.StringIO()
        self.enterContext(redirect_stdout(self.logs))

    async def job(self):
        request = dict(model=self.model, seconds=5, prompt='private-token https://example.invalid/?secret')
        reply = gateway.enqueue(request, '2133081303690362881')
        ident = json.loads(reply.text)['id']
        await gateway.jobs[ident]
        result = (self.root/'outputs'/f'{ident}.json').read_text()
        logs = self.logs.getvalue()
        for marker in ['private-token', 'example.invalid', 'secret', 'Bearer', 'data:image']:
            self.assertNotIn(marker, result + logs)
        failure = json.loads(logs.splitlines()[-1])
        self.assertEqual(failure['event'], 'video_failed')
        self.assertEqual(failure['id'], ident)
        self.assertEqual(failure['task_id'], '2133081303690362881')
        self.assertEqual(failure['operation'], 'TEXT_TO_VIDEO')
        self.assertTrue(failure['prompt_url_without_frame'])
        self.assertTrue(failure['frames'])
        self.assertNotIn(ident, gateway.jobs)
        return json.loads(result)

    async def test_diagnoses_only_the_current_model_start(self):
        async def startup(*args):
            self.log.write_text(self.oom)
            raise gateway.VideoFailure('video_model_start_failed', exit_code=1)
        with patch.object(gateway, 'switch', startup):
            result = await self.job()
        self.assertEqual(result['error'], 'video_gpu_out_of_memory')
        self.assertEqual(result['diagnostic'], dict(stage='model_start', free_mib=104, requested_mib=54, exit_code=1))
        with patch.object(gateway, 'switch', side_effect=RuntimeError('private-token')):
            result = await self.job()
        self.assertEqual(result['error'], 'video_model_start_failed')
        self.assertEqual(result['diagnostic'], dict(stage='model_start'))

    async def test_http_body_and_timeout_do_not_leak(self):
        with patch.object(gateway, 'switch'):
            response = self.client.post.return_value.__aenter__.return_value
            response.status = 503
            response.read.return_value = b'private-token'
            result = await self.job()
            self.assertEqual(result['error'], 'video_inference_http')
            self.assertEqual(result['diagnostic'], dict(stage='inference', http_status=503))
            self.client.post.side_effect = asyncio.TimeoutError('private-token')
            result = await self.job()
            self.assertEqual(result['error'], 'video_inference_timeout')

    async def test_service_interruption_is_persisted(self):
        ident = 'video_' + 'f'*32
        gateway.save(dict(id=ident, status='in_progress', model=self.model))
        request = MagicMock(match_info={'id': ident}, path='/v1/videos/'+ident)
        first = json.loads((await gateway.video(request)).text)
        self.assertEqual(first['error'], 'service_restarted')
        self.assertEqual(first['diagnostic']['stage'], 'recovery')
        self.assertEqual(first, json.loads((await gateway.video(request)).text))
        self.assertEqual(len(self.logs.getvalue().splitlines()), 1)


if __name__ == "__main__":
    unittest.main()
