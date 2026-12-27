# AgentStart Codex Worker

指定 Linux 机器主动领取任务，一次只运行一个 Codex。业务 API 和验收规则见[开发计划](../../docs/codex-dispatch/README.md)。配套的 [Codex 插件](../codex-plugin/README.md) 提供执行与交付说明，Worker 读取它的 Skill 文件。部署时保持 `tools/codex-worker` 和 `tools/codex-plugin` 目录相邻。

## 运行准备

1. 在 AgentStart 注册目标机器和设备令牌摘要。此机器使用对应原始设备令牌，不使用派单应用的令牌。令牌只从服务环境或密钥管理器注入。
2. 准备独立的低权限 Linux 用户或容器，安装 Node.js 24+、Git、Codex CLI 与任务需要的工具。需要 Linux `/proc` 挂载，系统时钟须同步。无需安装 npm 依赖。
3. 确认执行账号已通过 Codex 认证，或由密钥管理器配置 `CODEX_API_KEY`。模型调用可能计费。确认目标版本的 CLI 支持 `codex exec --json --ephemeral --ignore-user-config --output-schema`。
4. 先跑模拟用例。连接实际队列后，Worker 将立即启动获准范围内的真实任务。

| 环境变量 | 说明 |
|---|---|
| `AGENTSTART_CODEX_URL` | 必填，包含完整 API 基址，如 `https://example.org/agent-start/codex/v1`。禁用重定向，仅允许 HTTPS 或本机回环 HTTP |
| `AGENTSTART_WORKER_TOKEN` | 必填，目标机器专用的随机高强度凭证，不带 Bearer 前缀 |
| `CODEX_BIN` | 可选，指向受信的 Codex 绝对路径，默认从 PATH 查找 codex |
| `CODEX_HOME` | 可选，目标执行账号的专用 Codex 主目录。不要复用管理员或开发者的个人环境 |
| `AGENTSTART_HEARTBEAT_MS` | 可选，100–15000 毫秒，默认 15000。随剩余租期缩短而提前续租 |
| `AGENTSTART_MAX_BYTES` | 可选，单个文件大小上限，默认 16777216 字节，可下调至服务端上限以内 |
| `AGENTSTART_STATE_DIR` | 可选，私有绝对目录，如 `/var/lib/agentstart-worker`。由服务账号独占，权限 0700，无符号链接。启用加密的交付恢复缓存 |

在本目录执行以下命令。

```bash
npm test
# 一次恢复或领取，空队列立即返回
node src/cli.ts --once
# 常驻运行，每轮长轮询最长 25 秒
node src/cli.ts
```

`--once` 的退出码 0 表示已经处理本轮，包括无任务、完成、已上报失败或执行权撤销。最终任务状态查询 AgentStart。通信异常退出 1，启动配置不合法退出 2。常驻时网络故障会退避重试。发送 SIGTERM 或 SIGINT 时停止领取并终止当前 Codex 进程组。

### 常驻部署示例

下面的 systemd 示例假定服务账号、只读部署目录、CLI、模型授权和权限为 0600 的环境文件已由管理员准备好。按实际路径调整。保持一台设备一个 Worker 进程。不要将环境文件放在任务工作区、代码仓库或普通用户可读的位置。

```ini
[Unit]
Description=AgentStart Codex Worker
After=network-online.target

[Service]
User=agentstart-worker
WorkingDirectory=/opt/agentstart/tools/codex-worker
EnvironmentFile=/etc/agentstart/codex-worker.env
Environment=AGENTSTART_STATE_DIR=/var/lib/agentstart-worker
StateDirectory=agentstart-worker
StateDirectoryMode=0700
ExecStart=/usr/bin/node src/cli.ts
Restart=on-failure
RestartSec=5
KillMode=control-group
PrivateTmp=true
UMask=0077

[Install]
WantedBy=multi-user.target
```

## 执行与故障处理

- Worker 每次新建临时 Git 工作区。输入放在 `in/` 并添加顺序号，输出只收取 `out/` 的指定文件。只接受清单一致、非空且大小合规的普通文件，拒绝软链接、硬链接、多余文件和被替换的目录链接。类型和内容由服务端进一步核验。
- 支持 txt、md、csv、json、pdf、xlsx、docx、pptx、png、jpg、jpeg、patch 和 diff。生成 Office 等文件前应在目标机准备依赖。首版只使用派发的输入和临时仓库，不直接访问现有项目或持久保存代码变更。
- 任务说明走标准输入，Worker 固定子进程参数并只透传 PATH、HOME、语言设置、CODEX_HOME 和 CODEX_API_KEY。采用 workspace-write 沙箱，禁用交互审批，不自动信任工程。Worker 不把调度令牌、租约和路径参数交给模型。仅用于可信内部任务，沙箱仍可能读取同账号有权访问的文件。生产应隔离敏感目录、进程信息、网络和资源预算，避免子进程接触宿主凭据。
- 每次 HTTP 操作最多发起 4 次，重试保留原业务请求号或文件摘要。租约到期、续租失败或服务端撤销时停止执行。任务可能已调用收费服务，结果未知应按服务端记录核对，不要直接重跑。
- 默认仅在进程存活期间重试。启用 `AGENTSTART_STATE_DIR` 后，Worker 在上传前按设备凭据和 API 地址隔离，以 AES-GCM 密封当前交付所需的短期租约、结论、文件和请求号，无需保存模型密钥或原始设备令牌。恢复时先重传相同文件，已取得完整成果 ID 列表时直接重放原结单请求，不再调用 Codex。进程在模型执行期间或缓存完整写入前崩溃时不会重新执行模型。
- 完成、检测到冲突或下次启动发现租约过期后清理当前缓存。轮换凭据或修改基址前应先停机并确认无在途任务，旧缓存不能用新凭据恢复，应由管理员清理。主机异常断电后还需清理遗留的临时工作目录。缓存损坏或权限错误时应先检查平台任务，避免盲目重试。

## 测试边界

`npm test` 模拟 HTTP，调用独立的 [测试程序](test/fixtures/fake-codex.mjs) 产生 JSONL 事件。用例覆盖响应丢失重试、恢复、文件检查、取消进程组和本地租约失效，不连接模型。测试程序仅供测试，生产环境不要将 CODEX_BIN 指向它。
