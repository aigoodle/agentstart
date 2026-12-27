# AgentStart 自研插件选型与开发指南

**自研业务契约、权限和执行链，复用成熟协议与通用库。** 新需求先找现有能力，再决定需要加一个入口、一个适配器，还是一个新插件。第三方插件可用来对照用户体验、接口设计和异常处理。默认不把外部插件包、安装脚本或前端组件装进宿主。

## 从需求选扩展点

| 需求 | 首选改动 | 仓库实例 |
| --- | --- | --- |
| 同一动作换默认值、名称或使用场景 | 增加 `workflowNodes` 预设，不改执行代码 | [视频合成与多镜头拼接](../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/resources/plugins/compose/manifest.yaml) |
| 一个节点提供不同功能 | 分别声明动作的输入、输出和风险，在入口中组合 `actionIds` | [商品视频策划](../agentstart-integrations/agentstart-plugins/agentstart-plugin-example/src/main/resources/plugins/product-video-brief/manifest.yaml) |
| 同类模型换供应商 | 协议兼容时配置端点，有协议差异时补模型适配 | [SeedanceVideoModel](../agentstart-foundation/agentstart-model-provider/agentstart-model-volcengine/src/main/java/io/aigoodle/model/provider/volcengine/SeedanceVideoModel.java) |
| 已有受控工具能完成一次调用 | 直接复用工具；需要专用节点时再补表单与动作映射 | [工作流 TOOL 节点](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/ToolNodeExecutor.java) |
| 多个业务接口只差请求参数和响应字段 | 建议共用一个自研 HTTP 适配器，每个业务只维护声明和测试样本 | 下文的试点建议，尚未实现 |
| 有状态任务、复杂文件处理或专属业务规则 | 用自研 Java 插件或受控的自管服务，复用连接、任务和成果存储 | [视频任务服务](../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/java/io/aigoodle/plugin/video/VideoTaskService.java) |

**以视频为例。** [独立服务](../agentstart-server/pom.xml)已经组合通用视频插件和火山方舟模型适配器。仓库还保留了[独立 Seedance 插件](../agentstart-integrations/agentstart-plugins/agentstart-plugin-seedance/src/main/java/io/aigoodle/plugin/seedance/SeedanceVideoPlugin.java)，两处都涉及厂商任务提交、查询和取消。新增视频模型优先复用 `media.video/generate`。旧插件有自己的连接配置、任务记录和调用标识，迁移前先盘点旧流程和在途任务，避免重复提交付费请求。

## 怎样借鉴外部插件

| 对照对象 | 值得借鉴的做法 | 在 AgentStart 的取舍 |
| --- | --- | --- |
| [Dify 飞书多维表格插件](https://github.com/langgenius/dify-official-plugins/tree/main/tools/feishu_base/tools) | 将检索、读取、添加、更新、删除分为独立工具 | 读写分成不同动作，分别授权。设计器可把几种查询组合为一个节点，写入单独展示。 |
| [Dify 工具节点](https://docs.dify.ai/en/cloud/use-dify/nodes/tools)与[输出变量](https://docs.dify.ai/en/develop-plugin/features-and-specs/plugin-types/tool) | 在画布选择操作、绑定账号、引用结构化结果 | 沿用已有连接引用、`outputSchema` 和 `result.data`，保持下游绑定稳定。 |
| [n8n 节点开发方式](https://docs.n8n.io/integrations/creating-nodes/plan/choose-node-method/) | 普通 REST 操作用声明描述，复杂逻辑交给程序 | 保留有限的字段映射，遇到特殊签名或跨步骤事务就写适配器，避免把 YAML 发展成脚本语言。 |
| [n8n 节点版本](https://docs.n8n.io/integrations/creating-nodes/build/reference/node-versioning/) | 已存流程沿用原版本，新流程选择新版本 | 建议为已发布流程记录动作契约版本，升级时检查输入、输出、权限差异。当前异步恢复有插件版本检查，普通节点尚未锁定契约版本。 |

### 新插件提案可以直接回答这五个问题

1. 哪个真实流程需要它？最小输入、期望输出和失败样例分别是什么？
2. 项目里已有的插件、模型、工具或渠道缺了哪一步？
3. 官方接口文档和同类插件分别怎么处理？附链接及查阅版本，写清采纳和舍弃的理由。
4. 哪些数据会离开租户？谁能调用、用哪个账号、是否写入或计费、超时后能否安全重试？
5. 用哪个脱敏样本验证？旧流程、权限撤销和版本回退如何处理？

优先复用公开协议和独立测试用例。有必要引入第三方依赖时，记录来源、许可证、固定版本及更新责任人，按[软件供应链安全指南](https://cheatsheetseries.owasp.org/cheatsheets/Software_Supply_Chain_Security_Cheat_Sheet.html)持续跟踪。外部项目的代码、图标、说明和测试数据分别核对使用条件。

## 下一步建议：用两个只读动作验证通用适配器

以飞书多维表格为候选。现有[飞书渠道](../agentstart-integrations/agentstart-channels/agentstart-channel-feishu/src/main/resources/META-INF/agent-start/channels/feishu.yml)负责机器人消息。表格查询独立授权，不默认沿用机器人凭证。先用脱敏响应和本地模拟服务验证以下设计，尚未接入真实账号。

| 自研动作草案 | 输入 | 对外输出 | 验证重点 |
| --- | --- | --- | --- |
| `searchRecords` | 授权表引用、检索条件、分页游标 | `items`、`nextCursor`、`hasMore` | 分页、空结果、字段范围 |
| `getRecord` | 授权表引用、记录 ID | `recordId`、`fields` | 记录不存在、无权访问、敏感字段过滤 |

1. **契约层**沿用 [PluginManifest](../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/PluginManifest.java) 和[节点注册机制](plugin-workflow-nodes.md)。两个动作共用一个「表格查询」节点。可从 [OpenAPI](https://spec.openapis.org/oas/v3.1.1.html#operation-object) 提取候选参数，人工确定业务名称、授权范围与稳定输出。
2. **适配层**用一个平台维护的 `Plugin` 实现读取已审核的映射。首版只需服务引用、固定方法与路径、输入字段映射、响应字段选择、错误分类。连接服务保管密钥，平台在请求目标确定后注入认证。工作流变量只能填写获准的业务字段。
3. **执行层**走现有 `PluginConnectorProvider` 和 `ConnectorExecutionGateway`。已有自定义 HTTP 工具和 MCP 工具通过 ToolRegistry 发现，先复用可用的调用能力，避免将同一动作从工具映射回插件后又递归调用自身。
4. **验收**用第二个服务的只读查询复测。若只改声明和样本即可接入，且不改画布、工作流引擎和公共执行器，再扩大覆盖范围。若出现供应商特有逻辑，将差异留在适配层。

## 扩大使用范围前优先处理的边界

| 当前代码事实 | 建议的验收条件 |
| --- | --- |
| [远程插件协议](../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/remote/RemotePlugin.java)会传递调用身份、配置及解析后的凭证。 | 现有协议限可信自管服务。外部业务 API 只收到它需要的字段和专用认证。限制目标、重定向、响应体积和超时，校验第三方返回值。参考 [OWASP 出站请求防护](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html)和[第三方 API 使用指南](https://owasp.org/API-Security/editions/2023/en/0xaa-unsafe-consumption-of-apis/)。 |
| [插件提供方](../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/runtime/PluginConnectorProvider.java)统一标记 REVIEWED。[连接器网关](../agentstart-integrations/agentstart-connector/src/main/java/io/aigoodle/connector/execution/DefaultConnectorExecutionGateway.java)支持策略扩展，当前默认的渠道身份策略只覆盖部分调用场景。 | 独立管理来源审核、租户授权和账号配置。按租户、调用主体、动作、使用入口校验。撤销后，旧流程、Agent 工具和直接 API 都无法新发起该动作。参考 [OWASP 授权指南](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html)。 |
| [节点目录](../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/runtime/PluginWorkflowCatalog.java)允许按租户追加已注册动作的入口。[工具目录](../agentstart-integrations/agentstart-connector-tools/src/main/java/io/aigoodle/connector/tool/ConnectorToolProvider.java)还会把连接器动作映射为工具。 | 工作流可见、Agent 可选和运行时可调用分别控制。首版沿用部署清单。将来支持在线发布时，让目录、编译器和执行器读取同一版本，禁止只更新面板就宣称新动作已生效。 |
| [OpenSandbox 执行器](../agentstart-server/src/main/java/io/aigoodle/server/sandbox/OpenSandboxSkillExecutor.java)当前服务于 Skill 的 Python 脚本，要求确认禁止出网。 | 保持该隔离边界。需要离线计算时复用沙箱，访问外部 API 由受控适配器完成。接入外部 MCP 时审核具体工具和目的端，独立配置凭证，参见 [MCP 工具规范](https://modelcontextprotocol.io/specification/2025-06-18/server/tools)和[安全实践](https://modelcontextprotocol.io/specification/latest/basic/security_best_practices)。 |
