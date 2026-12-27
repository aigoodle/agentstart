# 插件体系盘点与工作流节点扩展

## 盘点：改造前的实际情况

基线：工作树 518712d。范围：Java 与远程插件、工作流引擎、Vue 设计器。统计的是仓库声明，不是某个租户的在线安装数量。

| 层 | 已有能力 | 问题与影响 |
|---|---|---|
| 插件声明 | PluginManifest 已有 action、输入输出 Schema、技能与宿主授权。5 个内置示例清单各声明 1 个 action。 | 只有图片生成、视频生成、视频合成使用 action.metadata.workflowNode；字段无独立契约，一条 action 不能直接生成多个预设入口，一个入口也不能组合多条 action。 |
| 发现 | Java Bean 和部署侧 YAML/JSON 共用 PluginConnectorProvider；ConnectorRegistry 有原子快照。 | /node-types 只列枚举。节点面板直接取全量 /connectors 后筛选，包含与流程无关的配置；非 Vue 调用方得重复解释元数据。 |
| 配置 | JsonSchemaForm 支持默认值、枚举、条件显隐、模型选择与变量引用。 | 面板与配置卡重复发现插件；卡片把目录、安装、连接一起加载，连接权限或网络失败会阻碍表单。切换动作不能只改 actionId，否则旧参数、超时和输出变量会串用。 |
| 执行 | CONNECTOR 已有参数解析、租户连接校验、网关、任务恢复和成果归档。 | 每个插件新增枚举或执行器会重复实现这条链。NodeExecutorRegistry 按枚举分发，不适合承载任意插件类型。 |
| 校验 | 后端执行前按 PluginSchemas 校验实际值，旧图保留 VIDEO_GENERATION 兼容入口。 | 迭代限制主要特判 media.video；新异步插件可能在不支持等待的分支提交作业。发布和运行分别构造编译器，也容易产生校验差异。 |
| 领域耦合 | 已有媒体模型引用、图片历史、口播、成果卡片等专用能力。 | ConnectorNodeExecutor、WorkflowTaskCard、ModelBindings、ConnectorNodeCard 仍有媒体 ID 分支。通用插件不应继续往这些分支加 ID。 |

**结论**：把“用户选择什么节点”与“引擎如何执行动作”分开。插件节点是设计器入口，不是新的执行权限。已有代码插件无需为了出现在面板而先创建一条安装记录；需要账号的操作仍须配置可用连接。保留原连接器节点处理消息和兼容场景。

## 分层与后续边界

- 插件维护动作及节点入口；管理端只返回可编排的节点和表单契约，不返回安装记录、配置 Schema、宿主授权或凭证。
- 目录默认使用进程内的已注册插件。数据库可维护节点组合和展示预设，不得存放可执行前端代码、任意调用地址或租户密钥。
- 设计器只写入稳定的节点标识、所选动作、业务参数、连接引用和下游变量，不复制动作目录。运行时按已注册动作重新检查，不以画布中的展示元数据授予权限。
- 专用媒体适配与成果归档暂时保留。后续可抽成按能力装配的领域适配器；不宜在接入普通插件时顺带重写历史图、外部任务恢复与成果协议。

## 在设计器中使用

1. 在节点的加号菜单选「插件节点」，输入节点标题、插件名、插件 ID 或功能名搜索。打开菜单时会刷新目录。
2. 直接选「多镜头拼接」，编辑方式已设为多镜头拼接。时间轴填上游对象引用或 JSON，切换为「保留区间」会显示原片与起止秒数。输入模式改变时，只清除因此隐藏的条件字段。
3. 多功能节点在右侧选择「功能」。切换会重建输入、超时、输出及任务卡设置，保留节点名称和连接引用。切换前请确认旧参数是否需要保留，切换后检查下游变量。
4. 默认不查询安装或账号列表。只有选择「连接设置 → 选择已配置连接」时才加载列表。可按需选择上游连接 ID。只有声明 `metadata.useDefaultConnection: true` 的动作会尝试使用租户中唯一的默认配置，多个候选需要显式选择。
5. 业务结果通常取 `result.data` 下的字段。图片、视频等既有成果别名保持兼容。循环画布只提供同步功能，普通主流程可以使用异步功能。

## 注册方法

插件根级 `workflowNodes` 引用同一清单的 `actions[].id`。Java 与远程插件使用相同声明。只增加编排入口时，无需增加 NodeType、Controller、执行器或 Vue 组件。

**一个插件提供多个入口**。以下为 [视频合成清单](../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/resources/plugins/compose/manifest.yaml) 中的注册片段。

```yaml
workflowNodes:
  - id: compose
    title: 视频合成
    actionIds: [compose]
  - id: timeline
    title: 多镜头拼接
    actionIds: [compose]
    defaults: {mode: TIMELINE}
```

**一个入口提供多个功能**。以下为 [商品视频策划示例](../agentstart-integrations/agentstart-plugins/agentstart-plugin-example/src/main/resources/plugins/product-video-brief/manifest.yaml) 中的组合。示例模块需引入对应 starter，独立服务默认只带图片与视频插件。示例的 prepare 需要 product.read 授权，outline 可直接处理手填数据。

```yaml
workflowNodes:
  - id: brief
    title: 商品视频策划
    actionIds: [prepare, outline]
```

| 配置 | 约定 |
|---|---|
| id、title、description、icon | 插件内 ID 唯一，标题必填。描述可省略，图标使用设计器已有名称。 |
| actionIds | 按声明顺序选择，第一个为初始功能。禁止空列表、重复、未知动作与非 ACTION 能力。 |
| defaults | 单功能入口的静态标量预设，覆盖属性 default。按属性 Schema 校验，拒绝未定义字段、密码字段、writeOnly 和变量模板。多功能节点在各自 inputSchema 中设默认值。 |
| inputSchema、outputSchema | 描述业务输入与结果。配置凭证仅放插件连接配置中，切勿写入动作 Schema、默认值和 UI 描述。 |
| metadata.uiSchema | 通过 order、fields、widget、enumLabels、showIf、allowVariable 配置排序、控件、选项文案、显隐与变量。 |
| metadata.executionMode | ASYNC 动作需要实现 AsyncPlugin，提交必须幂等。timeout 控制调用时限，metadata.taskTimeoutSeconds 控制任务等待秒数。 |

## 目录、存储与兼容

- **默认内存目录**。启动时从 PluginConnectorProvider 导出的清单注册，内置清单变更需重新部署。非空 workflowNodes 优先，否则从旧 metadata.workflowNode 转换。现有图片、视频插件可保持原声明。
- **按租户动态追加**。实现 [PluginWorkflowNodeSource](../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/PluginWorkflowNodeSource.java) 并注册为 Spring Bean。load(tenantId) 按当前租户查询，返回插件 ID 到入口列表的映射，无数据返回空 Map。每次请求独立合并，按插件 ID 和入口 ID 排序。同名冲突或无效引用会导致此次目录读取失败，建议保存时先校验。当前未新增数据库表、迁移或维护页面。
- **读取接口**。独立服务使用 `GET /agent-start/workflow-plugin-nodes`，Vue SDK 使用 `client.workflows.listPluginNodes()`。同一设计器共用目录与进行中的请求。旧服务返回 404 或旧 SDK 没有该方法时，才回退到连接器列表。目录请求不执行插件。
- **工作流持久化**。保存的 CONNECTOR 节点使用 provider=plugin、connectorId、workflowNodeId、actionId 和 inputs。旧图缺少入口 ID 时，配置卡按插件与动作匹配。入口下线时保留已存参数并提示。仅移除入口不会撤销动作执行权限，禁用能力应在插件与网关层处理。
- **编译与执行**。默认装配下，HTTP 校验、发布和运行使用同一编译器。按已注册动作检查必填字段来源，在循环和数组分支拒绝异步动作，忽略画布伪造的同步标志。运行时仍由网关处理身份、连接和任务恢复，变量解析后的实际值交给插件完整校验。

## 回归覆盖

目录测试覆盖新旧清单、重复与无效注册、租户隔离和预设校验。服务端测试覆盖真实目录接口、示例双功能、工作流编译与异步限制。Vue 测试覆盖菜单刷新和插入、切换功能、条件字段、连接按需加载、鉴权失败和入口下线。测试使用本地样例，不需要真实媒体生成或租户凭证。
