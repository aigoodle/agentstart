#!/usr/bin/env bash
# Install alongside the local Kokoro worker. Reuse its CUDA torch and audio dependencies.
set -euo pipefail
umask 077
src=$(cd "$(dirname "$0")" && pwd)
avatar=$(realpath "$src/../../agentstart-server/.local/digital-human")
test -x "$avatar/.venv/bin/python" && test -f "$avatar/avatar.py" || {
    echo '请先运行 install-avatar.sh 安装本地语音环境。' >&2
    exit 1
}
mkdir -p "$avatar/echo"
cd "$avatar/echo"
if [[ ! -x .venv/bin/python ]]; then uv venv --python 3.12 .venv; fi
avatar_site="$avatar/.venv/lib/python3.12/site-packages"
{ echo "$avatar_site"; cat "$avatar_site/local_torch.pth"; } > .venv/lib/python3.12/site-packages/avatar.pth
uv pip install --python .venv/bin/python --no-deps transformers==4.49.0 tokenizers==0.21.4 \
    huggingface-hub==0.36.0 diffusers==0.32.2 accelerate==1.10.1 peft==0.14.0 \
    ftfy==6.3.1 pyloudnorm==0.1.1 future==1.0.0

while read -r hash file; do
    if [[ -f "$file" ]]; then continue; fi
    case "$file" in
        code.tar.gz) url="https://codeload.github.com/antgroup/echomimic_v3/tar.gz/7e89489ca51c0d008fc1963ec6c03fc5bd0b9397" ;;
        weights/flash/*) url="https://huggingface.co/BadToBest/EchoMimicV3/resolve/311e176905a8c4c24b240b530488fe636ce4d249/${file#weights/flash/}" ;;
        weights/audio/*) url="https://huggingface.co/TencentGameMate/chinese-wav2vec2-base/resolve/3991242c806928916fff4a8c0e4f76acf661b743/${file#weights/audio/}" ;;
        weights/wan/*) url="https://huggingface.co/alibaba-pai/Wan2.1-Fun-V1.1-1.3B-InP/resolve/fc913c34361f4ec879e2f9c78b4f11ae50a937d1/${file#weights/wan/}" ;;
        *) exit 1 ;;
    esac
    mkdir -p "$(dirname "$file")"
    curl -fLSs --retry 5 --proto '=https' --proto-redir '=https' -C - -o "$file.part" "$url"
    printf '%s  %s\n' "$hash" "$file.part" | sha256sum -c -
    mv "$file.part" "$file"
done < "$src/echomimic.sha256"
sha256sum -c "$src/echomimic.sha256"
mkdir -p repo
tar xzf code.tar.gz --strip-components=1 -C repo
if [[ ! -e echomimic.py ]]; then ln -s "$src/echomimic.py" echomimic.py; fi
test "$src/echomimic.py" -ef echomimic.py
PYTHONPATH=repo .venv/bin/python -c 'import torch, cv2, pyloudnorm, soundfile, sherpa_onnx
from src.pipeline_wan_fun_inpaint_audio_2512 import WanFunInpaintAudioPipeline
from src.wav2vec2 import Wav2Vec2Model
if not torch.cuda.is_available(): raise RuntimeError("需要 CUDA GPU")'
echo 'EchoMimic V3 Flash 311e176905a8c4c24b240b530488fe636ce4d249' > .ready
echo 'EchoMimic V3 Flash 已就绪。请重新启动后端并启用 local-avatar / echomimic-v3-flash。'
