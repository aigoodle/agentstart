# AgentScope SDK 分发

模块位于 `agentstart-foundation`，模型提供商与 Agent 运行模块共同依赖，避免基础模型层反向依赖执行引擎。模块显式传递原生 HTTP 所需的 Reactor Netty，模型服务单独运行时无需引入 Agent Runtime。

该模块保留 SDK 的公开 `io.agentscope` 类型，将 SDK 使用的 Victools 4 和 JSON Schema Validator 2 重定位到 `io.aigoodle.runtime.agentscope.internal`。它们继续使用 Jackson 2。

聊天扩展包含 OpenAI、Ollama 和 DashScope。打包时用 `ServicesResourceTransformer` 合并 `META-INF/services/io.agentscope.core.model.spi.ModelProvider`，否则后加入的扩展可能无法被 `ModelRegistry` 发现。DashScope 只分发原生聊天所需代码，过滤依赖阿里独立媒体 SDK 的 `tool` 包。平台图片和视频走现有媒体适配器。

`agentscope-core` 以 provided 声明，用于解析版本与依赖，不传递原始 SDK jar。Shade 将 SDK 和两个旧 Schema 库写入分发 jar，其他运行依赖按普通 Maven 依赖传递。

生成工作在 generate-resources 阶段执行，随后解包到构建输出目录，使 reactor 的 `mvn test` 和 `mvn package` 都能使用同一套重定位类。每次构建先清理本模块的生成目录，避免旧 SDK 类残留。

IDE 首次导入时尚未生成这些类，因此直接使用 `io.agentscope` API 的模块还需显式声明同一 `${agentscope.version}` 的 `agentscope-core`：生产代码使用 `provided`，仅测试代码使用 `test`，并排除其全部传递依赖。SDK 依赖应放在该 API 依赖之前，确保 Maven 测试优先加载重定位后的实现。这样可以解析源码中的导入，同时避免原始 SDK 及旧 Schema 库进入服务分发包。首次运行测试或启动服务前，在根目录执行 `mvn -pl agentstart-server -am compile` 生成 SDK。

修改 SDK 或 Schema 库版本后，应验证注解工具、平台治理工具、数据库状态恢复以及 server 可执行 jar 中的依赖，确认没有再次引入原始 SDK 包。
