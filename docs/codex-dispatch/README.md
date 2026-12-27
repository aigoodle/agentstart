# 指定机器自动接单 · 开发与验收

[详细设计](plan.md) · [接口约定](openapi.yaml) · [模型输出](../../tools/codex-worker/result.schema.json)

首版按受信任的内部业务、指定 Linux 执行机、单机单并发设计。由调用方和工作流共用任务服务。默认不开启远程执行。先做无模型的全链路验收，再在目标机验证真实认证、额度与文件质量。

| 顺序 | 开发范围 | 通过条件 |
|---|---|---|
| A | 数据库任务与执行轮次 | 重复请求只建一单，异参冲突。并发领取只有一个有效轮次。相同领取请求可取回原轮次。取消、超时和失联后拒绝旧结果，结果未知不会自动重跑 |
| B | API 与设备授权 | 对照 OpenAPI 验证十个操作，独立的派单和设备身份，租户和目标由配置授权。拒绝伪造身份、跨租户、跨目标和过期租约。空队列长轮询可超时返回 |
| C | 文件与交付 | 可下载授权输入。纯结果禁止上传。文件模式要求清单完整、类型及大小合规、摘要匹配，重复上传返回原 ID。只允许有权限的调用者下载已成功提交的文件 |
| D | Worker 与交付技能 | 无需桌面操作即可接单，按白名单传递环境，命令参数固定。检查结构化回答、进程退出、文件和链接。取消或租约到期停止执行。上传或回执丢失时重试交付，不再次运行模型 |
| E | 工作流集成 | 目录可发现，execute 幂等返回句柄，query 等待或返回文字与文件，cancel 撤销任务。重建服务后仍可读取任务状态，保留原有业务审批 |
| F | 端到端与上线 | 本机回环 HTTP、临时数据库和模拟 Codex 跑通纯结果、文件、取消及异常。分别记录自动测试、真实目标机验证及未覆盖项，不将模拟执行算作真机通过 |

生产部署需单独确认目标机权限、存储可见性与模型用量。首次验收不连接生产数据库，不向外部派发任务。

## 首版验收记录

2026-12-25，A 至 E 的本地自动化验收已通过，F 已完成模拟联调，尚未在指定生产设备上启用。共 60 项定向测试通过，未跑全仓测试。

| 验收范围 | 实测结果 |
|---|---|
| Java 服务与回归 | 41 项通过，0 失败、0 跳过。其中授权 5 项、队列 13 项、控制器 7 项、集成 3 项、现有插件和成果回归 13 项。集成环境使用 H2 和内存对象存储，实际启动 HTTP 服务和 Node Worker，Codex 由测试程序模拟 |
| 数据库兼容性 | 同一组 13 项队列用例另在临时 PostgreSQL 14.15 上复测通过，包含并发领取、过期与撤权，未重复计入总数 |
| Worker | 19 项通过，覆盖文字、文件、丢失回执、交付恢复、取消及失联。TypeScript 严格检查通过 |
| 接口与构建 | OpenAPI 3.0.3 解析无报错，10 个操作、38 个正反例检查通过。服务端及依赖共 74 个 Maven 模块打包成功，已核对服务包内的路由类、插件、清单与建表脚本 |
| CLI 兼容性 | 使用本机 Codex CLI 0.177.0-alpha.2.1 和回环地址的模拟模型端点，确认非交互参数、结构化回复及完成事件。未调用真实模型 |

### 目标机上线前验收

1. 在隔离环境使用真实认证和私有对象存储。指定设备离线时派发脱敏任务，确认任务排队，其他设备无法领取。恢复上线后应自动领取，全程无需打开桌面。
2. 用真实模型分别执行一次纯结果任务和一次带输入文件的任务。核对输出内容、文件可读性、授权下载、实际用量和耗时，确认重复请求未创建第二单。
3. 在长任务运行中取消，确认进程停止、旧轮次无法提交。验证重启后的交付恢复和异常暂存对象的对账清理。工作流使用可信身份复测节点等待、下游读取和取消后再开放给用户。

## 本地验收

在仓库根目录用 JDK 21、Maven 3.9、Linux、Node.js 24 和 Git 执行。测试会启动临时回环 HTTP 服务，使用 H2、内存对象存储和 [Codex 模拟程序](../../tools/codex-worker/test/fixtures/fake-codex.mjs)。不需要模型认证。跨进程测试需要系统允许创建子进程和本机网络连接。

```bash
mvn -pl :agentstart-server -am -Dagentstart.build.directory=target/codex \
  -Dcodex.test.worker=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=CodexDispatchIntegrationTest,CodexControllerTest,JdbcCodexJobsTest,CodexPolicyTest,PluginAsyncTest,PluginWorkflowCatalogTest,ArtifactHttpIntegrationTest test
npm --prefix tools/codex-worker test
```

`codex.test.worker` 只控制测试是否启动 Node 子进程。不传这个开关时，普通 Java 构建无需安装 Node。用 [跨进程测试](../../agentstart-server/src/test/java/io/aigoodle/server/CodexDispatchIntegrationTest.java) 检查提交、领取、授权输入、中文文件名、完整下载、失败上报和取消。工作流测试还检查暂存文件不可见、重复请求回执一致、恢复下游读取和等待中取消。

## 开启服务

1. 将 [配置示例](application-codex.example.yml) 合并到独立服务的外部配置，替换租户、应用、设备和成果归属人。保持应用原有数据源、密钥和[私有成果存储](../../agentstart-context/agentstart-artifact/STORAGE.md)。服务端使用已有的 Spring Boot 独立服务启动方式。默认开关 `spring-agent.codex.enabled=false`，关闭时不会注册路由、数据库初始化和插件。
2. 为平台调用方、设备分别生成独立的随机令牌，建议各用 32 字节以上随机数。原值分别注入调用方和 Worker，服务端的 `CODEX_CLIENT_TOKEN_SHA256`、`CODEX_DEVICE_TOKEN_SHA256` 只配置令牌原文 UTF-8 的小写十六进制 SHA-256 摘要，不含换行或 Bearer 前缀。勿把原文写入仓库。身份从凭证和受管配置解析，设备只允许领取绑定到本机的任务。
3. 启动时默认运行[建表脚本](../../agentstart-integrations/agentstart-plugins/agentstart-plugin-codex/src/main/resources/db/codex-schema.sql)。由 DBA 迁移时先执行脚本再设置 `initialize-schema: false`。上线使用 HTTPS、限制来源和访问频率，关闭演示身份并接入宿主认证。在网关放通独立 API 的应用或设备 Bearer 鉴权，读取超时应大于 25 秒。部署集群使用相同的授权配置，变更授权后更新全部实例。
4. 目标机保留相邻的 [Worker](../../tools/codex-worker/README.md) 和 [Codex 插件](../../tools/codex-plugin/README.md) 目录。配置 `AGENTSTART_CODEX_URL` 为包含后缀 `/agent-start/codex/v1` 的服务地址，`AGENTSTART_WORKER_TOKEN` 为设备令牌。按 Worker 文档配置专用低权限用户和模型授权。每台设备只启动一个常驻进程。接入真实队列后，服务会执行任务并可能产生模型费用。

## 业务接入示例

以下命令会向所配置的队列真实派单。先设置 `BASE` 为完整 API 地址、`CALLER_TOKEN` 为派单令牌。新任务使用新请求号，网络重试保持请求号和所有参数一致。使用实际业务系统时由密钥管理器注入请求头。

```bash
curl --fail-with-body "$BASE/jobs" \
  -H "Authorization: Bearer $CALLER_TOKEN" -H 'Content-Type: application/json' \
  --data '{"clientRequestId":"report-001","targetId":"build-linux-01","instruction":"将 3 个通过、1 个失败的结果汇总成 Markdown，写入 report.md。","outputMode":"FILES_REQUIRED","requiredFiles":["report.md"]}'

# 从 202 响应取 jobId 作为 JOB_ID。查询直至终态
curl --fail-with-body -H "Authorization: Bearer $CALLER_TOKEN" "$BASE/jobs/$JOB_ID"

# 成功后从 result.artifactIds 取 ARTIFACT_ID
curl --fail -H "Authorization: Bearer $CALLER_TOKEN" \
  "$BASE/jobs/$JOB_ID/artifacts/$ARTIFACT_ID" -o report.md
```

- 只需结论时用 `RESULT_ONLY` 并省略 `requiredFiles`。输入引用 `inputArtifactIds` 只能指向同租户、同归属人、已就绪的成果。任务接收成果 ID，不直接接受本机路径或外部文件地址。
- 文件模式逐个上传，输入、输出各最多 32 个，单文件默认最多 16 MiB。支持 UTF-8 文本、Markdown、CSV、JSON、补丁、PDF、PNG、JPEG 和常用 Office 文档。校验限于清单、摘要、大小、格式和归属。报告数字、代码质量等仍需业务侧校验。
- 初始状态为 QUEUED。执行中依次为 RUNNING、可选的 UPLOADING。成功响应有 `result.text`、`result.artifactIds`。FAILED、CANCELLED、TIMED_OUT 和 NEEDS_ATTENTION 均结束本次执行。查看错误时关注 `error.code`。收到 NEEDS_ATTENTION 先核对实际执行情况，避免重复计费。
- 默认 1800 秒从建单开始计时。取消用 `POST /jobs/{jobId}/cancel`。结果与取消并发时先落库的一方生效。撤权配置加载后，队首任务在领取时复查，活动轮次拒绝续租和交付。撤销不会撤回已经完成的外部操作。

## 可视化工作流

配置 `workflows` 白名单后，在主流程添加「插件节点 → 交给 Codex」。授权按租户、用户、应用 ID 和目标机检查，仅使用服务端执行上下文。带工作流授权时禁止启用演示身份。独立 API 的令牌不能用来替代工作流授权。配置示例中的应用 ID 需对应真实应用，用户需有应用和输入文件的权限。涉及授权的工作流调试也可能真实派单。

动作是 `provider=plugin`、`connectorId=codex`、`actionId=run`。节点表单填写上述业务字段，去掉 `clientRequestId`，由执行标识生成幂等键。下游读取 `result.data.text` 与 `files`。节点等待时限 `taskTimeoutSeconds` 要覆盖排队、执行、上传和最后一次轮询，最长 86400 秒。组织工单确认、验收和发布仍由现有业务处理。

## 运维边界

- 临时 Git 工作区用于隔离每轮的输入与输出，不直接修改指定电脑上已有的仓库。首版支持可信内部文件任务，无法把任意外部指令当作安全的多租户代码运行。使用独立容器或低权限账号，限制敏感文件读取、出网和资源。
- 设备通过服务配置登记，修改后需要重启生效。建议设置 `AGENTSTART_STATE_DIR` 开启短期加密交付恢复。模型尚在执行时掉电不会自动重新执行，租约到期后需核对。模型认证和可用工具需在目标机用脱敏样本验证。
- 成功前服务端将文件放在保留的 `codex-staging:` 所有者下。存储写入与数据库提交无法跨系统原子完成，取消、失败、崩溃可能留下暂存文件或没有数据库记录的对象。现有存储接口未提供通用删除操作。上线时需在私有桶做对账和清理，排除有效任务和正式成果。不要对整个成果目录统一设置短期过期。
