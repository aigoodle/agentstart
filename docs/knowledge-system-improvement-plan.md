# AgentStart 知识库修复与文档解析改造计划

本轮交付范围为 [知识库问题报告](knowledge-system-audit.md) 的 P0、分段与检索相关回归修复，以及 [OCR 插件](ocr-plugin.md)。目标检测保留在终端。线上视觉模型另行评估，本轮不接入。

## 当前交付与验收

| 工作项 | 实现 | 验收重点 |
| --- | --- | --- |
| 01 创建、上传与预览 | 创建和追加使用同一导入组件，设置和导入共用规则编辑器。根据服务端能力显示检索策略，旧字段使用 `VECTOR`，多路召回写入 `ragPolicy` | 默认 JDBC 建库、逐文件状态及失败重试。禁止把已提交当成可检索。201 个分段可以翻到第 11 页 |
| 02 索引及数据保护 | 激活仅接受通过校验的 READY 或 RETIRED 版本。列表、邻段和手工修改按活动版本过滤。重解析先建立替换索引，人工修订文档禁止覆盖。按租户清理关联数据 | 空版本、部分版本和校验后计数变化的候选不能激活。嵌入失败保留旧段。禁用或删除子段后刷新父文。删除前检查静态引用及在途任务 |
| 03 分段一致性 | 六种模板共用同一规则快照。支持父块与子块各自的分隔符。按源文本切分，重叠和标题占用长度预算。修正 Markdown 代码块与表格、CSV 路由 | 连续 900 个汉字按子段 512、重叠 0 生成 512 和 388 两段。预览、入库、重解析一致。原 QA 库的默认值不变 |
| 04 检索 | 库内试查、传统接口、智能体、工作流与评测使用统一策略解析。合并元数据约束，使用活动版本中的可见分段返回证据。保留调用方预算 | 同策略下三行样例命中同一子段。扩展父文时去重并保留子段引用。必不匹配过滤返回零。当前工作流支持手动等值过滤 |
| 07 OCR | 使用插件 `vision.ocr` 的 `recognize` 动作。插件页维护本地或云端连接和租户默认值。工作流节点接收已授权图片成果 ID。知识库按页处理 | 预览零调用。混合 PDF 保留原文字层，只识别无文字层页面。成功页可以在同文档重试中复用。重新嵌入无需识别 |

## 解析与配置边界

```mermaid
flowchart TD
    Source[文件或粘贴文本] --> Reader[DocumentReader SPI]
    Reader --> Parsed[ParsedDocument 有序结构块]
    Parsed --> Mode{正式导入且开启 OCR}
    Mode -->|否| Split[按快照清洗和分段]
    Mode -->|是| Missing{图片或 PDF 无文字层页面}
    Missing -->|无| Split
    Missing -->|有| Bridge[DocumentOcr 接口]
    Bridge --> Gateway[ConnectorExecutionGateway]
    Workflow[工作流图片成果 ID] --> Gateway
    Gateway --> Plugin[vision.ocr / recognize]
    Plugin --> Connection[租户默认连接或显式选择]
    Connection --> Service[兼容协议的自管或云端 OCR 服务]
    Service --> Result[识别文本与可选文字块]
    Result -->|知识库按页写回| Split
    Result -->|工作流| Output[节点输出]
    Split --> Index[分段与向量索引]
```

- [DocumentExtractor](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/DocumentExtractor.java) 选择 Reader，指定 Reader 和自动选择都调用原有增强器。新增文件格式可以注册 `DocumentReader`。原有解析 SPI 保留。
- [DocumentOcr](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/DocumentOcr.java) 隔离知识库和插件运行时。[服务端桥接](../agentstart-server/src/main/java/io/aigoodle/server/PluginDocumentOcr.java) 通过受信任内部入口传图。工作流和插件试运行只开放 `artifactId`。
- [插件配置](ocr-plugin.md) 管理服务地址、令牌和默认连接。协议相同的服务可以直接切换，使用不同签名或数据结构的厂商需要适配器。只有一条可用连接时自动选用。多条没有指定默认时要求选择，避免猜测服务。
- 知识库只保存 `ocrEnabled` 开关，默认关闭。导入时优先使用显式提交的本批规则。没有提交时继承知识库默认值。预览不会提交图片给 OCR。同步导入逐页识别，开启异步队列后由后台处理。每张图片最大 10 MiB，每份 PDF 最多识别 20 页无文字层页面。
- 同一文档重试沿用已保存的成功页。如果外部服务收到请求后超时，本地无法确定该页是否已计费。重试前核对插件执行记录。作为新文档重新导入可能再次计费。

## 兼容与上线检查

1. 应用 [知识库增量字段](../agentstart-context/agentstart-knowledge/src/main/resources/db/knowledge-schema.sql) 和 [连接默认值迁移](../agentstart-integrations/agentstart-connector/src/main/resources/db/connector-schema.sql)。新文档保存规则快照，旧文档缺失快照时沿用原有兼容路径，无法确认历史修订时拒绝直接覆盖。已有数据不自动重切或重嵌入。
2. 先验证插件关闭时的纯文本、Markdown、CSV、原生 PDF 导入。按租户选定 OCR 服务后，用可授权的脱敏扫描页核对结果、费用和数据保留约定。服务方未提供真实连接前以本机模拟服务验收调用协议。
3. 版本创建只登记构建意图。内部写入方完成候选版本后才能校验并标记 READY。当前校验包含文档覆盖、分段数量、位置、内容、可见性和向量标识，内置 JDBC 存储还核对实际向量行。外部存储故障需要单独核实后端实际数据。禁止仅凭登记结果切换整库。
4. 更新默认规则只影响后续导入。对于人工修改、禁用、追加或删除过分段的文档，使用新文档进行对照。停止使用 OCR 时关闭规则开关和相应插件连接，保留已有识别结果与来源记录。

## 后续工作

| 阶段 | 范围 | 验收依据 |
| --- | --- | --- |
| 05 解析 SPI 扩展 | 为复杂文档增加可版本化的解析计划，统一知识库与工作流文档提取的结构、页码和坐标。提供 OCR 原图对照与校订 | 相同源文件和规则在各入口输出一致，命中证据可回到页和区域 |
| 06 完整重建与恢复 | 整库后台构建、原始版本回退点、外部向量完整性检查、人工修订迁移、费用上限和服务侧幂等查询 | 失败可恢复，激活前有完整性报告。重建可核对耗时、费用与覆盖范围 |
| 09 业务评测 | 用脱敏固定样本覆盖长表、跨页、混合扫描、无答案、静态与动态权限。比较单路、多路和重排 | 分别报告文字识别质量、Recall@K、MRR、引用准确率、延迟和成本 |
