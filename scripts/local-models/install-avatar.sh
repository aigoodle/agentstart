#!/usr/bin/env bash
# Linux, Python 3.12, uv, CUDA PyTorch, curl, GNU tar, and a C/C++ toolchain.
set -euo pipefail
umask 077
src=$(cd "$(dirname "$0")" && pwd)
dest="$src/../../agentstart-server/.local/digital-human"
torch_site="${AVATAR_TORCH_SITE:-$HOME/agentstart-local/omni/.venv/lib/python3.12/site-packages}"
if [[ ! -d "$torch_site/torch" ]]; then
    echo '请将 AVATAR_TORCH_SITE 设置为已安装 CUDA PyTorch 的 Python 3.12 site-packages 目录。' >&2
    exit 1
fi
mkdir -p "$dest"
cd "$dest"
if [[ ! -x .venv/bin/python ]]; then
    uv venv --python 3.12 .venv
    uv pip install --python .venv/bin/python -r "$src/avatar-requirements.txt"
fi
printf '%s\n' "$torch_site" > .venv/lib/python3.12/site-packages/local_torch.pth
.venv/bin/python -c 'import torch, cv2, sherpa_onnx, mediapipe, onnxruntime
if not torch.cuda.is_available(): raise RuntimeError("需要 CUDA GPU")'
if [[ ! -x ../bin/ffmpeg ]]; then
    mkdir -p ../bin
    ln -s "$(.venv/bin/python -c 'import imageio_ffmpeg; print(imageio_ffmpeg.get_ffmpeg_exe())')" ../bin/ffmpeg
fi

commit=c3e47eee2e626500017a0556b470d6d4182f85e8
weights=e4a2f60328ee7c32af585ac4b3cce299e4c8e254
while read -r hash file; do
    case "$file" in
        ditto.tar.gz) url="https://codeload.github.com/antgroup/ditto-talkinghead/tar.gz/$commit" ;;
        kokoro.tar.bz2) url="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_1.tar.bz2" ;;
        checkpoints/*) url="https://huggingface.co/digital-avatar/ditto-talkinghead/resolve/$weights/${file#checkpoints/}" ;;
        *) exit 1 ;;
    esac
    if [[ ! -f "$file" ]]; then
        mkdir -p "$(dirname "$file")"
        curl -fLsS --retry 4 --proto '=https' --proto-redir '=https' -o "$file.part" "$url"
        printf '%s  %s\n' "$hash" "$file.part" | sha256sum -c -
        mv "$file.part" "$file"
    fi
done < "$src/avatar.sha256"
sha256sum -c "$src/avatar.sha256"
if [[ ! -f ditto/stream_pipeline_offline.py ]]; then
    mkdir -p ditto
    tar xzf ditto.tar.gz --strip-components=1 -C ditto
fi
if [[ ! -f kokoro-multi-lang-v1_1/model.onnx ]]; then
    tar xjf kokoro.tar.bz2
fi
if [[ ! -e avatar.py ]]; then ln -s "$src/avatar.py" avatar.py; fi
test "$src/avatar.py" -ef avatar.py
echo '本地数字人已就绪。请完整重启 GoodleServerApplication 加载 local-avatar。'
