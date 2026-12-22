# AgentStart 本机 vLLM 服务

本机用户服务 `agentstart-vllm` 在 `http://127.0.0.1:18001/v1` 提供统一入口，后端为 vLLM 0.34.0 和 vLLM-Omni 0.34.0。内部端口 18002 随模型进程启停，不能直接接入。其他机器和容器的 localhost 并不指向这里。

## 本机数字人口播

数字人应用有三段推理。聊天中的意图识别、看图和文案使用上面的 vLLM 服务及 `qwen3-vl-4b`。指定音色与智能配音均由 [Kokoro](https://k2-fsa.github.io/sherpa/onnx/tts/all/Chinese-English/kokoro-multi-lang-v1_1.html) 在 CPU 上合成中文语音。[Ditto](https://github.com/antgroup/ditto-talkinghead) 在 GPU 上将人物首帧和声音合成为单段 3–15 秒的口播，主要生成口型与头部动作。前端保留六个旧音色标识以兼容已有项目，试听文件是本机重新合成的样音。智能配音根据提示选择预设音色和语速。

### 安装与检查

从项目根目录运行 `bash scripts/local-models/install-avatar.sh`。脚本针对 Linux、Python 3.12、uv、NVIDIA CUDA 和已安装的编译工具及 Python 开发头文件。独立虚拟环境只读复用本机 vLLM 环境的 CUDA PyTorch，可设置 `AVATAR_TORCH_SITE` 指向其他兼容的 site-packages。首次安装会下载固定版本的源码、[权重](https://huggingface.co/digital-avatar/ditto-talkinghead)和依赖，占用约 4.3 GB。请核对各模型和人脸检测辅助权重的使用许可。

文件存放在 `agentstart-server/.local/digital-human`，FFmpeg 位于同级的 `bin/ffmpeg`。从仓库根目录或 agentstart-server 启动后端，其他工作目录可用 `spring-agent.plugins.video.local-directory` 指定绝对路径。安装后需要重启 Spring Boot，注册 local-avatar 供应商下的 VIDEO 模型 `ditto-v0.4` 和 TTS 模型 `kokoro-v1.1-zh`。流程中的四个生成节点应绑定本租户的 Ditto 模型 ID，删除参数里的 `videoModelId` 引用，两个指定音色节点的 `narration.modelId` 绑定 Kokoro。无需将它们设置为全局默认模型。

模型通过标准输入接收文案、图片和声音，视频任务在本机串行使用 GPU。存储沿用应用的成果库，配置了远程对象存储时，上传和播放仍需访问该存储。视频服务离线时不会自动切换到云模型。测试可为 Maven 的 `LocalAvatarProviderTest` 传入 `-Davatar.home=<模型目录绝对路径> -Davatar.portrait=<获授权的测试人物 PNG 绝对路径>`，启用真实推理与模拟归档检查。

### EchoMimic V3 Flash

在已有 Kokoro 环境上运行 `bash scripts/local-models/install-echomimic.sh`。脚本在 `agentstart-server/.local/digital-human/echo` 建立单独的 Python 3.12 环境，复用本地 CUDA PyTorch、Kokoro 和 FFmpeg，校验 [EchoMimic V3](https://github.com/antgroup/echomimic_v3) 源码以及 [Flash Pro](https://huggingface.co/BadToBest/EchoMimicV3/tree/main/echomimicv3-flash-pro)、中文 Wav2Vec2、Wan 编码器和 VAE 的 SHA-256。权重约 20 GiB。请保留 `echomimic.py` 到仓库脚本的符号链接，以便它能导入同目录的 `avatar.py`。

重新编译视频插件并重启 Spring Boot。在 `local-avatar` 下启用 VIDEO 模型 `echomimic-v3-flash`。数字人应用的 `render`、`shoot`、`aiRender` 和 `aiShoot` 均使用该模型，前两个节点的 `narration.modelId` 继续使用当前租户的 Kokoro。编辑器读取已发布版本。不要把 Flash 设为通用文生视频默认模型。

智能配音在本机根据风格选声、调速。指定音色使用已有合成音轨。两种方式都将表演提示交给 Flash，文案和音轨独立传递。每段 3–15 秒，25 帧/秒，长边上限 768，单个推理窗口最多 81 帧。后续窗口衔接前一窗口末帧，使用完整音轨合成。长片可能出现人物细节漂移。Flash 和 Ditto 共用渲染锁。显存不足 9 GiB 时，Flash 最多等待 330 秒让其他模型释放显存，不会停止其他 GPU 进程。若存在其他持续使用显存的应用，任务仍可能失败。

从仓库根目录执行下列验收。测试使用项目内置虚拟主持人、本地 GPU 和模拟成果库，不调用应用工作流。

```bash
mvn -pl agentstart-integrations/agentstart-plugins/agentstart-plugin-video -am test \
  -Dtest=LocalAvatarProviderTest -Dsurefire.failIfNoSpecifiedTests=false \
  -Davatar.model=echomimic-v3-flash -Davatar.home="$PWD/agentstart-server/.local/digital-human" \
  -Davatar.portrait="$PWD/frontend/react-antdx-chat/modules/digital-human/src/assets/brand-presenter.png"
```

## 凭据与连接

令牌位于 `~/agentstart-local/omni/access.env`，仅文件所有者可读写。API Key 填 TOKEN 等号右边的完整值，Base URL 填 BASE_URL 的值。HTTP 请求头使用 `Authorization: Bearer <TOKEN>`。不要把凭据文件提交到仓库，或将密钥放入前端代码。

```bash
cd ~/agentstart-local/omni
cat access.env
```

AgentStart 的供应商名称为 vllm。对话、向量、图片和视频分开选择，原有默认值保持不变。图片和视频需要加载最新的 agentstart-model 与 agentstart-plugin-video 模块。视觉理解属于 LLM。已有知识库切换向量模型时需重建索引。

| 模型 ID | 能力 | 权重目录，相对于 ~/agentstart-local/omni/models/ |
| --- | --- | --- |
| qwen3.8-27b | 中文写作、代码、推理，UD-Q4_K_M | Qwen3.8-27B-GGUF |
| gpt-oss-20b | OpenAI 开放权重推理模型，MXFP4 | gpt-oss-20b-GGUF |
| deepseek-v4.1-distill-qwen-9b | 社区蒸馏版，底座为 Qwen 9B，Q4_K_M | DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-GGUF |
| ministral-3-8b | Mistral AI 多语言指令模型，Q4_K_M | Ministral-3-8B-Instruct-2512-GGUF |
| qwen3-vl-8b | 中文对话、图片和视频理解 | Qwen3-VL-8B-Instruct-AWQ-4bit |
| qwen3-vl-4b | 轻量视觉理解 | Qwen3-VL-4B-Instruct-FP8 |
| gemma3-4b | 图片和文本 | gemma-3-4b-it-int4-awq |
| deepseek-r1-8b | 推理 | DeepSeek-R1-0528-Qwen3-8B-AWQ |
| deepseek-r1-1.5b | 小型推理 | DeepSeek-R1-Distill-Qwen-1.5B |
| qwen3-embedding | 1024 维文本向量 | Qwen3-Embedding-0.6B |
| z-image-turbo | 文生图 | Z-Image-Turbo |
| minimax-h3 | 文生视频，包含原生音轨 | MiniMax-H3 |
| wan2.1-t2v | 文生视频 | Wan2.1-T2V-1.3B-Diffusers |
| wan2.2-ti2v-5b | 文生视频、单图首帧生视频 | Wan2.2-TI2V-5B-Diffusers |

Qwen3-VL 8B、Gemma 3 和 DeepSeek 8B 分别使用 cyankiwi、gaunernst、stelterlab 提供的社区量化权重。Z-Image 复用了本地 ComfyUI 的 BF16 权重并转换为分片，补齐了 VAE 和模型配置。其余使用上游仓库的模型。请按各模型许可使用。

## Python 调用示例

在 `~/agentstart-local/omni` 目录中运行，使用已安装的 probe.py 读取本地密钥和地址。以下示例可分别执行。文生图直接返回 Base64，文生视频返回异步任务 ID。视频下载链接一小时内可用，可重新查询生成新链接。下载链接应当保密。

```python
from probe import api
import base64
import time
from pathlib import Path

print(api('models'))
reply = api('chat/completions', {
    'model': 'qwen3-vl-4b',
    'messages': [{'role': 'user', 'content': '用一句话介绍你自己'}],
    'max_tokens': 256
})
print(reply['choices'][0]['message']['content'])
vector = api('embeddings', {'model': 'qwen3-embedding', 'input': '本地知识库'})
print(len(vector['data'][0]['embedding']))

image = api('images/generations', {
    'model': 'z-image-turbo', 'prompt': '雪山日出，湖面倒影', 'size': '512x512'
})
Path('snow.png').write_bytes(base64.b64decode(image['data'][0]['b64_json']))

job = api('videos', {
    'model': 'wan2.1-t2v', 'prompt': '湖面上一艘红色帆船缓慢驶过',
    'seconds': 2, 'size': '480x320'
})
while job['status'] in ('queued', 'in_progress'):
    time.sleep(5)
    job = api('videos/' + job['id'])
print(job)
```

将上例的模型名设为 `minimax-h3` 可生成带声音的 MP4。支持 1 至 5 秒和 320x192、480x320、640x352、832x480，默认 2 秒、480x320。提示词可描述环境音。模型按 24 fps 生成，网关将多出的帧和音频一起裁掉。当前仅开放文字输入。

本机使用 [MiniMax H3 FL2VA 剪枝版与 Qwen3-VL 32B 编码器](https://huggingface.co/leejet/MiniMax-H3-GGUF)（均为 Q4_K_M）及 [Comfy-Org 的视频和音频 VAE](https://huggingface.co/Comfy-Org/MiniMax-H3)。权重与校验值在 `~/agentstart-local/omni/models/MiniMax-H3/`。网关持有 GPU 锁期间按需调用 `h3-runtime/sd-cli`（stable-diffusion.cpp c48ce01），任务完成后进程退出。无需另开端口。迁移机器时先检查该程序能否通过 `--list-devices` 识别 GPU，再核验四个文件并创建模型目录里的 `.ready` 标记。

Wan2.1 文生视频支持 1 至 5 秒，分辨率为 320x192、480x320、640x352 或 832x480。文件保存在 `outputs/<任务ID>.mp4`，也可用带认证的 GET /v1/videos/<任务ID>/content 下载。请定期检查磁盘用量。图片一次一张，推荐 512x512。

## 本地视频生成

从项目根目录运行 `python3 scripts/local-models/install-wan22.py`，脚本需 Python 3.11 以上和 requests。首次运行下载约 34 GB，使用固定修订版，逐文件校验完成才写入 .ready。模型来自 [Wan-AI](https://huggingface.co/Wan-AI/Wan2.2-TI2V-5B-Diffusers)，推理使用 [vLLM-Omni](https://docs.vllm.ai/projects/vllm-omni/en/latest/user_guide/examples/offline_inference/image_to_video/)。模型名为 `wan2.2-ti2v-5b`，使用现有 vllm 供应商及本机网关。已有服务更新 gateway.py 后需在空闲时重启。

视频生成应用的编辑器定稿直接读取文案、风格、画幅和时长。自由对话通过本机 qwen3-vl-4b 梳理意图。视频生成插件的 `inputs.prompt` 需要包含有效文本。模型参数为 `duration`（1 至 10 的整数秒）和 `size`（576x320、320x576、416x416、384x512 或 512x384）。图生视频可选择本轮上传或会话中的已存图片，使用首帧比例，尺寸对齐到 32 像素。支持不超过 5 MB 的 JPG、PNG、WebP，外部图片链接请先上传。生成文件无音轨。

网关接收可选的 `input_reference` 内嵌图片。后端按租户和用户权限读取首帧，再通过同一网关的鉴权接口提取视频。成果仍存入应用原有对象存储。视频生成时请避免重启网关或并行启动其他占用大量显存的程序。

为控制显存和长镜头变形，单次推理最多生成 81 帧。5 秒以内按每秒 16 帧采样，超过 5 秒按每秒 8 帧采样并用 FFmpeg 插帧到每秒 16 帧。网关处理完完整的 MP4 后核对帧数，再把任务标记为完成。建议选用构图简洁、主体清晰的单张原图，避免带界面、文字的截图和拼图。

在本目录运行 `~/agentstart-local/omni/.venv/bin/python -B -m unittest test_video_gateway.py` 可离线检查首帧、时长限制、视频索引、成片帧数、失败诊断与日志脱敏。

### 按视频任务号追踪故障

1. 用报错中的数字任务号搜索 IDEA 日志的 `taskId=`。同一条记录会给出 `runId`、`nodeId`、`model` 和 `operation`。请求进入网关后，`vendorTaskId` 对应网关返回的 `video_…`。如果出现 `prompt_url_without_frame`，说明地址只在提示词中，网关收到的是纯文本。工作室图生视频需要上传图片，首帧生成不具备精确替换人脸的能力。
2. 网关收到的 `X-AgentStart-Video-Task-Id` 会写入结构化日志的 `task_id`。在 Linux 终端输入实际任务号即可查找相关事件。

```bash
read -rp '视频任务号 ' task_id
journalctl --user -u agentstart-vllm --no-pager -o cat | grep -F -- "\"task_id\": \"$task_id\""
```

3. 查找 `video_failed` 的 `diagnostic.stage`、错误码、数值指标与异常位置。网关仅分析本次任务期间追加的模型日志。需要进一步排查时，`model_log` 指向 `~/agentstart-local/omni/logs/` 中的文件，`log_start` 和 `log_end` 是任务对应的字节范围。原始模型日志可能含私有信息，分享前请脱敏。
4. 有数据库权限时，以参数绑定的方式查询当前租户的 `plugin_video_task`，核对 `id`、`vendor_task_id`、`last_error`、`attempts` 和 `result_json` 中的 `diagnostic`。旧任务可能只有通用错误码，需要用网关 ID 和创建时间对照模型日志。新版本不回写历史记录。

| 现象 | 核对内容 |
| --- | --- |
| `video_gpu_out_of_memory` | 看 `model_start` 或 `inference` 阶段，以及可用和申请的显存。模型启动时失败，缩短成片通常无法解决加载问题 |
| `video_model_start_failed`、`video_model_start_timeout` | 查看本次模型初始化的日志范围和退出码 |
| `video_inference_http`、`video_inference_timeout` | 检查推理接口状态码和服务日志。网关不转发原始错误正文 |
| `video_invalid_mp4`、`video_encode_failed`、`video_incomplete` | 查看文件格式、FFmpeg 退出码、期望与实际帧数 |
| `service_restarted` | 网关重启打断了排队或执行中的任务 |
| `video_poll_failed` | 在 Java 日志按任务号查找 `Video poll error`、阶段、尝试次数和根异常位置。轮询退避不重新提交生成请求 |

Java 日志对任务状态变化、失败与异常做记录。轮询线程从加密任务配置恢复原有追踪上下文，退出后清理。新增日志不写入提示词、图片、签名地址、鉴权头或 HTTP 响应正文。

## 视觉理解

直接调用 chat/completions 可传 image_url 或 video_url，使用内嵌 data URL。请求体上限 32 MiB，视觉 token 和文本合计受 8192 上下文限制。较长视频可用本地抽帧工具，最多 6 帧，不分析音轨。

```bash
~/agentstart-local/.venv/bin/python ~/agentstart-local/vision.py photo.jpg '请描述画面'
~/agentstart-local/.venv/bin/python ~/agentstart-local/vision.py clip.mp4 '按时间描述变化' --frames 6
```

## 运行维护

系统一次加载一个模型。调用不同模型会先释放旧进程，冷启动可能需要数十秒。空闲约 4 分钟后自动释放。生成过程中切勿重启服务。生成请求超时后先检查任务状态，避免重复提交。不要让其他程序同时占用大量显存。

```bash
systemctl --user status agentstart-vllm
journalctl --user -u agentstart-vllm -n 40
ls -lh ~/agentstart-local/omni/logs/
systemctl --user restart agentstart-vllm
```

服务定义位于 `~/.config/systemd/user/agentstart-vllm.service`。部署目录下的 gateway.py 为运行副本，修改仓库版本后需要同步并重启。runtime.env 设置离线加载。依赖列表记录在 requirements.lock。Ollama 已停用，原权重保留在 ~/.ollama/models。回退时先停 vLLM，再启动 agentstart-ollama 并在 AgentStart 中重新启用对应条目。

## 语音合成

模型 `qwen3-tts` 对应 `~/agentstart-local/omni/models/Qwen3-TTS-12Hz-1.7B-CustomVoice`，使用同一 Token 和显卡调度。请求 `POST /v1/audio/speech`，响应直接返回音频字节。语音配置文件 `qwen3-tts.yaml` 需和 gateway.py 一起放在服务工作目录。

```bash
python3 ~/agentstart-local/omni/speech.py '你好，欢迎来到我的工作室。' --voice serena -o welcome.wav
python3 ~/agentstart-local/omni/speech.py '今天我们来聊聊人工智能。' --voice uncle_fu -o intro.mp3
```

可选音色有 serena、vivian、uncle_fu、dylan、eric、ryan、aiden、ono_anna、sohee。网关仅开放预设音色。默认 serena，支持 WAV、MP3，语速范围 0.5 到 1.5，单次最多 800 个字符，长文建议分段。首次请求需要加载模型。AgentStart 本地数字人使用单声道 WAV，口播长度仍受数字人插件限制。

```python
from openai import OpenAI
from pathlib import Path

env = dict(line.split("=", 1) for line in (Path.home() / "agentstart-local/omni/access.env").read_text().splitlines())
client = OpenAI(base_url=env["BASE_URL"], api_key=env["TOKEN"], timeout=600, max_retries=0)
with client.audio.speech.with_streaming_response.create(
    model="qwen3-tts", voice="serena", input="你好，很高兴认识你。", response_format="wav"
) as response:
    response.stream_to_file("hello.wav")
```

## 大模型的量化部署

上表四款 GGUF 在本机只开放文本对话。模型目录中的 source.txt 记录下载地址、提交版本和 SHA-256。对应权重来自 [Unsloth Qwen3.8](https://huggingface.co/unsloth/Qwen3.8-27B-GGUF)、[ggml-org GPT-OSS](https://huggingface.co/ggml-org/gpt-oss-20b-GGUF)、[Jackrong 社区蒸馏](https://huggingface.co/Jackrong/DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-GGUF) 和 [Unsloth Ministral](https://huggingface.co/unsloth/Ministral-3-8B-Instruct-2512-GGUF)。GPT-OSS 独立于 ChatGPT 在线产品。蒸馏模型与 DeepSeek 官方 V4 系列的能力和参数规模存在差异。

这四款模型由现有网关按需启动 llama.cpp b13360 的 CUDA 12.8 版本。二进制和运行库放在 ~/agentstart-local/omni/llama/。没有额外的常驻服务。启动时根据可用显存分配 GPU 层，目标预留 2048 MiB，其余权重由 CPU 和内存承载。使用原有 Token 调用 /v1/chat/completions，切换模型时需等待前一个任务结束。AgentStart 中仍选择 vllm 供应商。建议给推理模型保留 2048 个或更多输出 token，避免推理阶段用完额度。上下文上限 8192，包含输入和输出。
