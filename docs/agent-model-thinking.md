# Agent 节点模型参数与关闭思考

工作流模型选择器将参数保存到 model.completionParams。此前 AgentNodeExecutor 只读取顶层 modelSettings 或旧的 model.completion_params，当前界面中的 enable_thinking:false 因而可能没有进入 AgentDefinition。

修复后按以下顺序合并，后者覆盖前者的同名字段：

1. model.completion_params（兼容旧工作流）。
2. model.completionParams（当前模型选择器）。
3. 顶层 modelSettings（API 显式覆盖）。

空的 modelSettings 不会遮蔽模型选择器参数。enable_thinking、thinkingMode、thinking_mode 表达同一个思考开关；较新一层配置这些别名时，移除旧层的其他别名，避免 false 被旧的 enabled 覆盖。不会修改原始工作流数据。

AgentScope 的使用路径是 AgentDefinition.modelSettings → AgentScopeModels → AgentScopeProviderModels.forAgent → ModelOptions → SDK GenerateOptions → 原生 formatter/serializer → HTTP transport。Qwen 的关闭开关在 DashScope 原生请求中写入 `parameters.enable_thinking`，在 OpenAI 兼容请求中写入顶层 `enable_thinking`。节点覆盖优先于 provider 默认设置，不只是前端隐藏思考内容。工具前后模型调用均使用同一个执行配置，自动记忆、压缩与规划也复用该已配置模型。

模型选择器左侧参数开关表示是否启用参数覆盖；要明确关闭 Qwen 思考，应启用这一参数并选择 False。没有启用参数覆盖时，继承模型自己的默认行为。修改后保存工作流草稿或重新发布对应版本。

供应商语义必须分别判断：当前 Qwen/dashscope 支持 enable_thinking:false；Ollama 使用 think:false。OpenAI 的现有 thinkingMode=disabled 映射为 reasoning_effort=low，并不代表完全禁用推理；openai-compatible 等自定义供应商不自动推断厂商参数，可通过 extraBody 显式配置。不能保证所有模型都支持关闭思考。SDK ThinkingBlock 与界面请求等待动画也不等同：运行时只把正文 TextBlock 的增量推送到聊天正文，等待动画表示请求仍在处理。

验证（2026-12-09）：21 项定向后端测试通过。新增真实 SDK formatter/serializer/client 测试通过注入内存 HttpTransport 捕获最终 HTTP 请求 JSON，验证 provider 默认 true、Agent 首轮 false、工具结果回传后第二轮 false，同一缓存模型的无覆盖调用仍为 true，且保留其他参数和工具调用关联；未请求真实模型服务。工作流集成测试使用当前 completionParams 形状，验证参数在两次模型调用中均为 false。兼容旧字段、空顶层设置和覆盖别名的回归通过。

后端源码需重新编译并重启后生效；未重启现有 IDE 管理的应用进程。
