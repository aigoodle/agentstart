# 短剧工坊

入口为 `/chat/#/short-drama`，默认打开制片台。流程草稿为「短剧工坊」，本环境应用 ID 为 `2133044367202299905`。[流程图 JSON](short-drama-workflow.json) 与已保存草稿的 14 个节点、13 条连线对应。编译校验不调用模型，也不发布应用。

## 本地推理

短剧工坊的文字和图片节点都绑定到服务端的 `vllm` 供应商。网关地址为 `http://127.0.0.1:18001/v1`，见[本机 vLLM 服务说明](../scripts/local-models/README.md)。网关一次只加载一个模型，切换模型或首次使用会有冷启动时间。模型不可用时流程报错，不会切回云端模型。其他应用的默认模型不受影响。成果仍按服务端配置写入 COS。

| 分支 | 实现 | 限制 |
| --- | --- | --- |
| 全剧规划、分集、拆镜 | Qwen3-VL 8B（`qwen3-vl-8b`） | 8192 token 上下文，输出上限依次为 2560、3072、3584 token |
| 单镜绘图 | Z-Image Turbo（`z-image-turbo`） | 竖屏 512×768、横屏 768×512、方屏 512×512，每次一张 |
| 合成 | FFmpeg | 画面按成片比例居中裁切，片长与输出分辨率独立于生图尺寸 |

文字请求按组装后的总长度做预检，超过 3800 个 UTF-16 单元时提示精简。实际 token 数随文本变化。续写包含全剧主线、当期阶段和最近三集前情。优化已有剧情时，长剧规划先使用各集摘要，续写仅附本批原剧资料。绘图描述最多 3900 个 UTF-16 单元，为流程附加提示留出空间。

## 使用流程

1. 在项目设定中填写片名、画幅和风格，在人物与场景中维护角色和地点。剧集页支持手写剧本，也可规划全剧，确认后逐批生成分集草稿。
2. 在制片台选集并点击「剧本拆镜」。按行拆镜在浏览器完成，非空行各生成一镜，并将【场景名】后面的镜头切到该场景。智能拆镜将本集剧本、人物与场景文字交给模型，规划景别、运镜及动作。两种方式都在确认采用后才替换分镜，按名称复用或添加人物与场景。
3. 点选镜头更新画面和时长，拖动缩略图或用前后箭头调整顺序。分镜画布中的位置不影响播放顺序。可上传素材、复用自己的成果，或按需生成单张图片。补齐画面只处理没有素材的镜头，逐镜保存。图片模型接收文字设定，不接收人物照片。
4. 播放时间轴检查节奏，选择保留原声或压入对白字幕。确认合成会将仍在本地的镜头图片保存到成果库。视频按时长从头截取，过短则定格末帧并补静音。图片以静帧显示，文字对白只用于字幕，音效字段仅作为制作说明。
5. 在「成片记录」预览或下载当前剧集的最近 20 个版本。导出方案只包含项目数据、本地参考图与云端成果编号。移除项目或替换素材不删除已归档的文件。浏览器内的项目、历史和配额独立于服务端成果库，公用终端需隔离浏览器会话。

## 安装与配置

1. 服务端从仓库根目录构建，例如 `mvn -Partifact-cos -pl agentstart-server -am package -DskipTests`。部署并重启更新后的服务。确认 `media.compose/compose` 的编辑方式包含 `TIMELINE`，且 `media.image/generate` 可用。原始上传接口为 `POST /agent-start/short-drama/media?filename=...`，请求体是原始文件，鉴权沿用宿主。反向代理需允许 25 MB 请求体和长连接。
2. 本机 FFmpeg 需支持 libx264、AAC、libass 及常用图片解码，中文字体推荐 Noto Sans CJK SC。按 `DIGITAL_HUMAN_FFMPEG`、服务目录下的 `.local/bin/ffmpeg`、PATH 依次查找。与现有数字人剪辑共享并发限制，临时目录在任务结束后清理。
3. 使用[成果存储配置](../agentstart-context/agentstart-artifact/STORAGE.md)。服务默认使用 COS，私密凭据只在服务端设置。核对 `ARTIFACT_STORAGE_PROVIDER=cos`、`ARTIFACT_COS_SECRET_ID`、`ARTIFACT_COS_SECRET_KEY`、`ARTIFACT_COS_REGION`、`ARTIFACT_COS_BUCKET` 及访问策略。使用私有桶和临时授权访问时关闭公开读图。生产环境需使用独立用户身份。预览和下载通过成果库按当前持有人重新授权。
4. 在模型管理中确认 vLLM 支持 LLM 和 IMAGE，并启用 `qwen3-vl-8b` 与 `z-image-turbo`。若只显示对话与向量，请先更新服务端的 `agentstart-model` 并重启。网关令牌只保存在服务端供应商凭据中。后端部署在容器或其他机器时需配置可访问的受信网关地址。完成配置后在应用管理中发布短剧工坊。迁移租户时配置前端工作区的 `VITE_SHORT_DRAMA_APP_ID` 并构建。前端只调用发布版本。
5. 前端目录 `frontend/react-antdx-chat` 执行 `pnpm build`，开发预览使用 `pnpm dev`。在新项目中选择载入《午夜来信》可得到三张本地示例画面。应用就绪后可用第一集检查 24 秒竖屏、字幕和成果归档。这个合成请求不会调用图片或视频模型，但会上传三张图片并写入 MP4。

## 接口与费用

工作台经 `/chatapi/agent-start/internal/apps/{appId}/chat/completions` 传递 `data.parameters.operation`。写作返回 `outputs.answer`，素材任务通过 SSE 返回 `outputs.answer.files`。网关中断后不会自动重发。停止等待或刷新不会撤回已提交的请求，请先核对运行记录和成果库。

| 操作 | 输入 | 实现 |
| --- | --- | --- |
| PLAN | 项目设定与创作要求 | 文本模型生成全剧规划 |
| EPISODES | 已确认的规划和前情 | 每批最多 2 集，单集目标超过 120 秒时每批 1 集 |
| BOARD | 本集剧本与资产文字 | 文本模型拆镜，前端验证后由用户确认 |
| FRAME | 镜头提示词、size | 本机生成一张图片并转存成果库 |
| COMPOSE | timeline | 服务端按成果编号读取素材，使用 FFmpeg 拼接并归档，不经过模型 |

一次合成限 1–24 镜、每镜整数秒、合计最多 120 秒、每镜字幕最多 120 个 UTF-16 单元。图片上传支持 JPG、PNG、WebP（5 MB），视频上传支持 MP4、WebM（25 MB）。成果库还支持已入库 MOV。合成器按租户和用户校验所有素材，去重后总大小不超过 300 MB，成片不超过 100 MB。画面居中裁切至 720×1280、1280×720 或 720×720，输出 H.264、30 fps、AAC 双声道 MP4。

## 离线验证

从仓库根目录执行以下测试。测试使用隔离数据库、回环端口的模拟 vLLM 接口与内存对象存储，检查实际请求参数、生图归档和恢复、FFmpeg 编码，不调用 GPU 或真实 COS。

```bash
DIGITAL_HUMAN_FFMPEG="$PWD/agentstart-server/.local/bin/ffmpeg" mvn -pl agentstart-server -am -Dtest=VllmProviderTest,DigitalHumanComposerTest,ShortDramaIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
cd frontend/react-antdx-chat
node --test --test-isolation=none scripts/short-drama*.test.mjs
pnpm check:modules
pnpm build
```
