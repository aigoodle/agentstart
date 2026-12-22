"""Fetch the pinned Wan 2.2 TI2V checkpoint for the local vLLM-Omni gateway."""
import concurrent.futures
import hashlib
import time
from pathlib import Path

import requests

REPO = 'Wan-AI/Wan2.2-TI2V-5B-Diffusers'
REVISION = 'b8fff7315c768468a5333511427288870b2e9635'
ROOT = Path.home() / 'agentstart-local/omni/models' / REPO.split('/')[1]


def verified(path, item):
    if path.stat().st_size != item['size']:
        return False
    if 'lfs' in item:
        with path.open('rb') as fp:
            return hashlib.file_digest(fp, 'sha256').hexdigest() == item['lfs']['sha256']
    prefix = b'blob ' + str(item['size']).encode() + b'\0'
    return hashlib.sha1(prefix + path.read_bytes()).hexdigest() == item['blobId']


def download(item):
    name = item['rfilename']
    if not name.endswith(('.safetensors', '.json', '.model')):
        return
    dest = ROOT / name
    partial = dest.with_suffix(dest.suffix + '.part')
    if not dest.resolve().is_relative_to(ROOT.resolve()) or partial.is_symlink():
        raise ValueError('Invalid weight path')
    dest.parent.mkdir(exist_ok=True, parents=True)
    if dest.exists():
        if not verified(dest, item):
            raise ValueError(f'Existing file failed verification: {name}')
        return
    for attempt in range(6):
        pos = partial.stat().st_size if partial.exists() else 0
        if pos >= item['size']:
            if verified(partial, item):
                partial.rename(dest)
                return
            pos = 0
        try:
            headers = {'Range': f'bytes={pos}-'} if pos else {}
            with requests.get(f'https://huggingface.co/{REPO}/resolve/{REVISION}/{name}',
                              stream=True, timeout=90, headers=headers) as response:
                response.raise_for_status()
                with partial.open('ab' if response.status_code == 206 else 'wb') as output:
                    for block in response.iter_content(1024 * 1024):
                        output.write(block)
            if verified(partial, item):
                partial.rename(dest)
                print('verified', name, flush=True)
                return
        except requests.RequestException as error:
            print('retry', name, type(error).__name__, flush=True)
        time.sleep(attempt * 4 + 1)
    raise ValueError(f'Failed to download or verify {name}')


def main():
    response = requests.get(f'https://huggingface.co/api/models/{REPO}/revision/{REVISION}?blobs=true', timeout=30)
    response.raise_for_status()
    metadata = response.json()
    if metadata['sha'] != REVISION or not metadata['siblings']:
        raise ValueError('Unexpected revision or empty weight manifest')
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        list(pool.map(download, metadata['siblings']))
    (ROOT / '.ready').write_text(REVISION + '\n')
    print('Finished and verified all model weights')


if __name__ == '__main__':
    main()
