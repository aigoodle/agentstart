"""Local image and sampled video understanding. Inputs stay on this host."""
import argparse
import base64
import io
import json
import urllib.request
from pathlib import Path

import av
from PIL import Image, ImageOps


def encode(image, bound):
    image.thumbnail((bound, bound))
    buf = io.BytesIO()
    image.convert("RGB").save(buf, "JPEG", quality=90)
    return base64.b64encode(buf.getvalue()).decode()


def frames(source, count):
    with av.open(source, options={"protocol_whitelist": "pipe"}) as media:
        stream = media.streams.video[0]
        duration = stream.duration or int((media.duration or 0) / av.time_base / stream.time_base)
        if not duration:
            raise ValueError("视频缺少时长信息")
        start = stream.start_time or 0
        previous = None
        for i in range(count):
            target = start + duration * (2 * i + 1) // (2 * count)
            media.seek(target, stream=stream)
            for frame in media.decode(stream):
                if frame.pts is not None and frame.pts >= target:
                    if frame.pts != previous:
                        yield float((frame.pts - start) * stream.time_base), encode(frame.to_image(), 560)
                        previous = frame.pts
                    break


def analyze(path, prompt, model, count):
    with path.open("rb") as source:
        try:
            image = Image.open(source)
        except Image.UnidentifiedImageError:
            source.seek(0)
            samples = list(frames(source, count))
            if not samples:
                raise ValueError("无法提取视频帧")
            times = ", ".join(f"{t:.2f}s" for t, _ in samples)
            prompt = f"以下为同一视频按时间顺序抽取的画面，时间点为 {times}。请仅根据可见信息回答。\n{prompt}"
            images = [data for _, data in samples]
        else:
            images = [encode(ImageOps.exif_transpose(image), 1280)]
    config = Path.home() / "agentstart-local/omni/access.env"
    env = dict(line.split("=", 1) for line in config.read_text().splitlines() if "=" in line)
    content = [{"type": "text", "text": prompt}]
    content.extend({"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + data}}
                   for data in images)
    request = urllib.request.Request(
        env["BASE_URL"] + "/chat/completions",
        data=json.dumps({"model": model, "stream": False,
                         "messages": [{"role": "user", "content": content}],
                         "temperature": 0, "max_tokens": 1024}).encode(),
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + env["TOKEN"]})
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with client.open(request, timeout=300) as response:
        answer = json.load(response)["choices"][0]["message"]["content"]
        if not answer.strip():
            raise RuntimeError("模型没有返回正文，请缩短问题或减少抽帧数")
        return answer


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path)
    parser.add_argument("prompt", nargs="?", default="请用中文描述画面及其变化。")
    parser.add_argument("--model", default="qwen3-vl-4b")
    parser.add_argument("--frames", type=int, choices=range(1, 7), default=6)
    args = parser.parse_args()
    print(analyze(args.file, args.prompt, args.model, args.frames))
