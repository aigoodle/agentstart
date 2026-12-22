"""Offline Kokoro speech and Ditto portrait rendering. Run in the model directory."""
import base64
import fcntl
import gc
import json
import math
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path.cwd()
FFMPEG = ROOT.parent / "bin" / "ffmpeg"
os.environ.update(OMP_NUM_THREADS="4", OPENBLAS_NUM_THREADS="1",
                  IMAGEIO_FFMPEG_EXE=str(FFMPEG), MPLCONFIGDIR=str(ROOT / "cache"))
sys.path.insert(0, str(ROOT / "ditto"))
headers = Path.home() / "agentstart-local/omni/headers/usr/include"
if headers.is_dir():
    os.environ["C_INCLUDE_PATH"] = os.pathsep.join(map(str, (headers / "python3.12", headers)))


def speech(job, data):
    import numpy as np
    import sherpa_onnx as sherpa
    import soundfile as sf

    folder = ROOT / "kokoro-multi-lang-v1_1"
    def paths(*names):
        return ",".join(str(folder / name) for name in names)
    model = sherpa.OfflineTtsKokoroModelConfig(
        model=paths("model.onnx"), voices=paths("voices.bin"), tokens=paths("tokens.txt"),
        lexicon=paths("lexicon-us-en.txt", "lexicon-zh.txt"), data_dir=paths("espeak-ng-data"))
    tts = sherpa.OfflineTts(sherpa.OfflineTtsConfig(
        model=sherpa.OfflineTtsModelConfig(kokoro=model, num_threads=4),
        rule_fsts=paths("phone-zh.fst", "date-zh.fst", "number-zh.fst")))
    text = data["text"].strip()
    if not 1 <= len(text) <= 200:
        raise ValueError("invalid speech length")
    audio = tts.generate(text=text, sid=data.get("speaker", 3), speed=float(data.get("speed", 1)))
    samples = np.asarray(audio.samples, dtype=np.float32)
    sr = audio.sample_rate
    if len(samples) < sr // 10 or not np.all(np.isfinite(samples)) or np.max(np.abs(samples)) < 0.001:
        raise ValueError("empty speech")
    target = float(data.get("target") or 0)
    if target and not 3 <= target <= 15.05:
        raise ValueError("invalid target duration")
    # Preserve whole words when editing a specific interval. Never cut the end of the script.
    desired = min(target or 15, 15)
    if len(samples) > sr * desired:
        tempo = len(samples) / (sr * desired)
        if tempo > 1.5:
            raise ValueError("speech too long")
        samples = np.frombuffer(subprocess.run([
            FFMPEG, "-loglevel", "error", "-f", "f32le", "-ar", str(sr), "-ac", "1", "-i", "-",
            "-af", f"atempo={tempo * 1.015:.5f}", "-f", "f32le", "-"],
            input=samples.tobytes(), capture_output=True, timeout=30, check=True).stdout, dtype="<f4")
    end = int(sr * (min(target, 15) if target else 3))
    samples = np.pad(samples, (0, max(0, end - len(samples))))
    if len(samples) > sr * 15:
        raise ValueError("speech too long")
    sf.write(job / "voice.wav", samples, sr, subtype="PCM_16")


def render(job, data):
    import cv2
    import numpy as np
    import soundfile as sf
    from scipy.signal import resample_poly
    from stream_pipeline_offline import StreamSDK
    from PIL import Image, ImageOps
    from io import BytesIO

    if "audio" in data:
        (job / "voice.wav").write_bytes(base64.b64decode(data["audio"], validate=True))
    else:
        speech(job, data)
    wav, sr = sf.read(job / "voice.wav", dtype="float32")
    if wav.ndim != 1 or not 3 <= len(wav) / sr <= 15:
        raise ValueError("invalid local audio")
    wav = resample_poly(wav, 16000, sr)
    Image.MAX_IMAGE_PIXELS = 25000000
    with Image.open(BytesIO(base64.b64decode(data["portrait"], validate=True))) as src:
        picture = ImageOps.exif_transpose(src).convert("RGB")
    picture.thumbnail((1280, 1280), Image.Resampling.LANCZOS)
    picture = ImageOps.pad(picture, tuple(math.ceil(x / 16) * 16 for x in picture.size))
    frame = np.array(picture)
    if data.get("watermark", True):
        cv2.putText(frame, "AI", (18, 38), cv2.FONT_HERSHEY_SIMPLEX, .8, (35, 35, 35), 4, cv2.LINE_AA)
        cv2.putText(frame, "AI", (18, 38), cv2.FONT_HERSHEY_SIMPLEX, .8, (245, 245, 245), 2, cv2.LINE_AA)
    Image.fromarray(frame).save(job / "frame.png")
    cfg = ROOT / "checkpoints" / "ditto_cfg" / "v0.4_hubert_cfg_pytorch.pkl"
    sdk = StreamSDK(str(cfg), str(ROOT / "checkpoints" / "ditto_pytorch"))
    features = sdk.wav2feat.wav2feat(wav)
    sdk.setup(str(job / "frame.png"), str(job / "render.mp4"), online_mode=False)
    sdk.setup_Nd(N_d=math.ceil(len(wav) / 640))
    sdk.audio2motion_queue.put(features)
    sdk.close()
    sdk.avatar_registrar.source2info.landmark478.model.detector.close()
    del sdk.avatar_registrar
    gc.collect()
    subprocess.run([FFMPEG, "-nostdin", "-loglevel", "error", "-y",
                    "-i", sdk.tmp_output_path, "-i", job / "voice.wav",
                    "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac",
                    "-movflags", "+faststart", job / "ready.mp4"], timeout=60, check=True)
    (job / "ready.mp4").replace(job / "result.mp4")


if __name__ == "__main__":
    os.umask(0o077)
    mode, path = sys.argv[1:]
    job = Path(path).resolve(strict=True)
    payload = json.load(sys.stdin)
    if mode == "speech":
        speech(job, payload)
    elif mode == "video":
        with (ROOT / "gpu.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            render(job, payload)
    else:
        raise ValueError("unsupported mode")
