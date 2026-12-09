# 成果文件：生成、节点、会话与预览下载

## 完整链路

```text
图片/视频/企业插件完成生成
    → 持久化生成回执（防止转存重试再次生成）
    → 登记文件来源和归属
    → 节点保持 WAITING / STORING，后继节点不执行
    → 转存私有 MinIO，保存 bucket / object_key / byte_size
    → 文件 READY，恢复同一执行
    → 输出统一 ArtifactFile，所有地址属于成果模块
    → 下游节点 / END / 聊天响应 / 会话历史保存文件 ID 和稳定地址
    → 前端向成果模块鉴权，取得短期文件访问票据
    → 成果模块流式读取私有 MinIO，提供图片、视频和下载响应
```

`agentstart-context/agentstart-artifact` 管理文件生命周期；plugin 负责生成和接入；workflow 负责等待、恢复和变量传递；web 提供鉴权接口。前端不依赖 MinIO 地址、供应商临时地址或它们的 SDK。

## 统一文件结构

后端 `ArtifactFile` 与前端 `@agentstart/sdk/artifacts` 定义同一协议：

```json
{
  "artifactId": "64位文件ID",
  "filename": "image.png",
  "kind": "image",
  "mimeType": "image/png",
  "byteSize": 2469282,
  "status": "READY",
  "url": "/agent-start/artifacts/<id>/content",
  "previewUrl": "/agent-start/artifacts/<id>/content",
  "downloadUrl": "/agent-start/artifacts/<id>/content?download=true"
}
```

这些是应用内稳定路径，不包含访问票据。实际 API 前缀遵循 `spring-agent.web.base-path`。宿主/客户端负责添加自己的代理或服务域名。

图片输出：`files`、`images`、`imageUrl`；视频输出：`files`、`video`、`videoUrl`，同时保留 taskId、status、usage 等业务字段。旧的 imageUrl / videoUrl 字段仍存在，其内容改为成果模块地址。

流程节点同时提供直接变量 `image.files[0]`、`image.images[0].artifactId`、`image.imageUrl` 等，保留已有 `image.result.data.*` 路径。插件 manifest 和编排器输出面板均声明这些字段。

变量池支持 `files[0]`、`files.0.url` 和数组投影。完整变量引用传递 Map/List，END 保持结构，不再把文件对象转换成 Java Map.toString；聊天阻塞响应提供结构化 outputs、conversation_id、run_id，文本回退使用 JSON。流式完成事件和会话记录也沿用成果引用。

## 文件作为后继节点输入

- 图片插件的 referenceImages 可引用整个 ArtifactFile、文件数组或成果内容路径。服务端按原 tenant / owner 校验，再在模型边界解析临时对象访问地址。
- 视频插件的参数支持相同文件引用；解析发生在请求幂等哈希计算之后，临时签名变化不会造成重复提交冲突。
- 文档提取节点的 contentRef 可指向 ArtifactFile 或成果路径，从存储读取真实内容和文件名；单次提取限制 32 MiB。
- 企业插件返回 `files: [{url, filename, mimeType}]` 后进入相同归档门槛；重新输出已有成果引用时校验归属并复用文件，不重复转存。

只有供应商调用边界临时使用内部对象地址；节点输出、会话记录和前端不会保存它。插件的其他业务字段和内容块保留，已归档的原地址会被成果路径替换。

## 数据与恢复

- `generated_artifact` 是主表：每份文件一行，记录 tenant、owner、conversation、execution、run、node、来源、类型、MIME、bucket、object_key、大小、状态、重试与时间。按会话聚合，无需单独分组表。
- `artifact_generation` 是生成回执表：记录执行、插件版本、请求哈希和生成结果，用于存储失败或重启后的恢复。完成后回执内容替换为成果结构，清除原始来源。增加此表是为了区分“需要重试存储”与“需要再次生成”。
- 文件幂等键为 tenant + owner + execution + output slot。转存队列使用 15 分钟租约和条件更新；五次失败进入 FAILED，可手动重试。
- 完成生成后只重试文件存储；不会因为转存失败再次调用模型。回执存在时，即便非幂等节点在写入 WAITING 检查点前中断，也能按同租户、用户、执行、插件版本的确认回执恢复。
- 未取得供应商确定结果、也未持久化回执的非幂等调用仍禁止自动重放，需先核对供应商状态。
- 后台恢复使用检查点中保存的原始执行用户，文件归属不会变成调度线程或另一个恢复请求的用户。

文件转存使用磁盘临时文件；默认文件上限 512 MiB，data URL 字符串上限 40,000,000。成功后主表清空 source_url。网络来源限制为公开 HTTPS，检查重定向、大小和超时。

## 成果 API 与前端

| 默认接口（前缀 /agent-start） | 能力 |
| --- | --- |
| `POST /artifacts` | 企业应用登记文件，tenant / owner 由当前身份决定 |
| `GET /artifacts?limit=100&offset=0` | 元数据列表，按会话展示 |
| `GET /artifacts/{id}` | 状态、大小、类型和归属信息 |
| `GET /artifacts/{id}/file` | READY 文件的统一 ArtifactFile |
| `GET /artifacts/{id}/url?download=false` | 鉴权后签发指向成果模块的短期访问地址 |
| `GET /artifacts/{id}/content` | 鉴权或校验文件票据后，流式预览/下载 |
| `POST /artifacts/{id}/retry` | 重试失败转存，不重新调用生成模型 |

内容接口提供 Content-Type、Content-Disposition、Accept-Ranges、单段 Range / 206 / 416。WebFlux 使用有界 IO 线程流式读取，Servlet 使用 StreamingResponseBody，均及时关闭存储流。HTML、SVG、Office 等以附件下载；文件不会开放公共读权限。

前端 `ArtifactImage`、`ArtifactVideo`、`ArtifactDownload` 以及 Markdown 渲染器共用 `@agentstart/client/artifacts`。展示时按文件 ID 重新鉴权并取票据，刷新或恢复会话不依赖旧签名。业务结果、编辑器、历史缩略图和成果库均接入同一能力。新生图响应缺少 READY 文件 ID 或成果地址时，前端拒绝将其标记为成功，不会把供应商链接写入新会话。短期票据不写入会话持久化数据。

## 调试配置

已参考 `boot-school-server/school-server/src/main/resources/application-dev.yml`，在同一调试 MinIO 使用独立私有 bucket `agentstart-artifacts`。原校园项目和 bucket 没有修改。

实际配置只在 Git 忽略且权限为 600 的 `agentstart-server/.env.local`：

```dotenv
ARTIFACT_MINIO_ENDPOINT=<共用调试服务器 S3 API 地址>
ARTIFACT_MINIO_ACCESS_KEY=<access-key>
ARTIFACT_MINIO_SECRET_KEY=<secret-key>
ARTIFACT_MINIO_BUCKET=agentstart-artifacts
ARTIFACT_ACCESS_SECRET=<稳定随机签名密钥，多实例使用同一值>
```

预先创建私有 bucket，并给服务凭证授予读写权限。浏览器只访问成果服务，不再要求它直接连接 MinIO。外部宿主的网关如对内容路径实施统一登录拦截，应允许有效文件票据请求到达成果模块，由模块校验票据和文件归属。

默认自动初始化 DDL；DBA 管理表结构时设置 `spring-agent.artifacts.initialize-schema=false` 并执行 `src/main/resources/db/artifact-schema.sql`。Spring Boot 4 请求缓冲配置为 `spring.http.codecs.max-in-memory-size`，服务配置已修正。

```bash
mvn -pl agentstart-server -am package -DskipTests
python3 scripts/run-server.py --env agentstart-server/.env.local --port 18091
```

验收页面为 `http://localhost:5074/chat/#/artifacts`，代理到 18091；原 IDEA 18090 进程未中断。IDEA 启用新版需重新导入 Maven、加载本地环境配置并重启。

## 验收标准与证据（2026-12-09）

| 验收项 | 标准与测试 |
| --- | --- |
| 存储门槛 | 存储期间 WAITING，后继节点调用次数为 0；READY 后才恢复执行 |
| 类型传递 | files[0] 对象传给后继节点；文档提取读取真实文件内容；END 保持数组/对象 |
| 原生图片到视频 | ArtifactNativeMinioChainTest：实际原生插件、持久化流程、真实 MinIO；仅模型供应商边界使用样片模拟，无收费请求 |
| 输出归属 | 最终 outputs 只有成果模块路径，无 data URL、供应商地址、MinIO 签名或短期票据 |
| 存储故障与恢复 | 模拟连续五次失败、手动重试和新宿主实例恢复；生成计数始终为一次 |
| 中断窗口 | 非幂等节点有确认回执时恢复，没有确认结果时不自动重新生成 |
| 用户隔离 | 查询、重试、读取、模型参考文件均校验原 tenant / owner；异步恢复不丢失执行用户 |
| 内容代理 | 通过成果接口逐字节校验图片/视频；Range 返回正确 206 和唯一 Content-Range；越界 416、伪造票据 403 |
| 前端恢复 | 统一组件解析稳定引用；刷新重新取访问票据；生成结果保存 artifactId 和规范地址 |
| 回归 | Java 关键链路、React 测试和构建、Vue 编排相关测试和类型检查 |

真实 MinIO 链路测试需要环境变量 `ARTIFACT_TEST_MINIO_ENDPOINT`、`ARTIFACT_TEST_MINIO_ACCESS_KEY`、`ARTIFACT_TEST_MINIO_SECRET_KEY`：

```bash
mvn -pl agentstart-server -am test -Dtest=ArtifactNativeMinioChainTest -Dsurefire.failIfNoSpecifiedTests=false
```

测试使用独立随机 bucket，最后清理自己的对象。主调试 bucket 保留三份明确标记的内置素材验收样例。证据位于 `output/artifact-acceptance-20261209`。

既有旧聊天中的供应商临时地址不自动回溯迁移；新的插件执行、节点输出和会话从此使用统一成果引用。短剧目前按视频文件与运行/节点信息归档，未额外建立剧集、镜头业务模型。

本轮定向回归结果：后端 83 项、React 87 项、Vue 编排相关 7 项通过，类型检查、模块边界与正式构建通过；详细计数见 `output/artifact-acceptance-20261209/closed-loop-tests.json`。


## 同步生图误报与地址解析修复（2026-12-09）

- `stream=false` 聊天与流式聊天一致，通过 `followAutomatic` 等待文件转存及异步插件完成；不再把自动 WAITING 判定为失败。成功后才写入完整回答历史。
- ANSWER 模板中的对象、数组使用 JSON 序列化，并支持 `files[0].url`，避免输出 Java `{success=true, ...}` 文本。
- 持久化和节点间使用稳定 URI；浏览器预览时取访问票据，通过 `/chatapi` 代理拼成当前网关完整地址，不把供应商地址或临时票据存回节点。
- 兼容已经生成的 Java Map 文本，恢复其中的 artifactId、READY 状态和文件元数据。
- 用户给出的 `fc5d6762-fe5f-404f-aa49-c22661eacfe2` 已在数据库核实最终为 SUCCESS；给出的图片在 18090 和 5073 代理均返回 200、image/png、4,413,346 字节。

本次新增修复的定向测试为 Java 19 项、React 全套 94 项及 TypeScript 类型检查；服务器重新打包通过。更新包已在独立 18091 验证，IDEA 18090 需重启以加载修改后的类。
