"""Turn text into a local WAV or MP3 using the authenticated AgentStart gateway."""
import argparse
import json
from pathlib import Path
import urllib.error
import urllib.request


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("text", help="Text to read aloud")
    parser.add_argument("-o", "--output", type=Path, default=Path("speech.wav"))
    parser.add_argument("--voice", default="serena")
    parser.add_argument("--speed", type=float, default=1.0)
    parser.add_argument("--language", default="Auto")
    parser.add_argument("--instructions", default="")
    args = parser.parse_args()
    fmt = args.output.suffix.lower().lstrip(".")
    if fmt not in ("wav", "mp3") or args.output.exists():
        parser.error("请选择尚不存在的 .wav 或 .mp3 文件")
    path = Path.home() / "agentstart-local/omni/access.env"
    env = dict(line.split("=", 1) for line in path.read_text().splitlines() if "=" in line)
    payload = dict(model="qwen3-tts", input=args.text, voice=args.voice, speed=args.speed,
                   instructions=args.instructions, language=args.language, response_format=fmt)
    request = urllib.request.Request(
        env["BASE_URL"] + "/audio/speech", data=json.dumps(payload).encode(),
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + env["TOKEN"]})
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with client.open(request, timeout=600) as response:
            audio = response.read()
    except urllib.error.HTTPError as exc:
        parser.error(f"语音合成请求失败，HTTP {exc.code}。请核对音色、语速和文字长度。")
    if len(audio) < 44 or (fmt == "wav" and audio[8:12] != b"WAVE"):
        parser.error("未收到完整音频")
    with args.output.open("xb") as dest:
        dest.write(audio)
    print(args.output.resolve())


if __name__ == "__main__":
    main()
