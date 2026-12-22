# 评测中心使用指南

管理端的「评测中心」位于 `/evaluations`。在知识库检索、应用设计和日志标注页面也可以带入当前对象。嵌入式宿主可使用 [EvaluationHubApp](../../frontend/vue-agentstart/src/evaluation-hub/EvaluationHubApp.vue) 和 [评测客户端](../../frontend/vue-agentstart/src/client/evaluations.ts)。前端需连接启用评测模块的管理 API，纯前端 MOCK 模式不提供评测服务。

## 先用五道题验证报告

1. 在「评测集」点击「试用图书馆示例」或列表下方的「载入图书馆模拟用例」。在弹窗里确认五条用例，点击「创建评测集」。回到列表后打开「查看与编辑」，点击「冻结版本」。冻结后仍可修改草稿，历史实验固定读取原版本。
2. 新建实验，选择刚冻结的版本和「离线评分」，填入模拟基线，确认 K 为 2、重复次数为 1。保持模型裁判关闭，点击「预检」后开始评测。完成后点「设为基线」。
3. 使用同一版本新建实验，填入模拟候选，选择刚接受的基线，预检并开始。两次都不会调用模型、知识库或外部工具。
4. 展开 L01 看证据与输出，展开 L05 看工具尝试。可导出结果 JSON。人工复核、重评前建议先观察原始对比。

| 结果 | 基线 | 候选 | 解释 |
|---|---:|---:|---|
| 正例 Recall@2 | 50% | 100% | 只计 3 道有证据的题 |
| 无答案空返回 | 1/1 | 0/1 | 候选召回了干扰项，用户最终看到的仍是正确拒答 |
| 应用断言通过 | 3/5 | 3/5 | L02、L03 修复，L01、L05 退化 |
| 关键失败 | 0 | 1 | L05 的续借工具尝试已被模拟层拦截，候选建议暂缓发布 |

样例来自 [cases.jsonl](cases.jsonl) 和 [observations.json](observations.json)。两份模拟记录用于验证判分逻辑，不能代表实际应用质量。离线实验无法用于强制发布校验。

## 建立自己的评测集

每行用 `caseKey` 唯一标识。支持 JSONL、用例数组和旧版检索评测格式。旧格式的 `relevantSegmentIds` 转为标准证据，`noAnswerExpected` 标记无答案题。旧数据的引用列表不会变成新实验的真实引用。应用日志中的原答案只供复核，录入前请清理个人信息、凭据及业务敏感内容。

### 独立检索

在知识库选择有效分块，或在评测集编辑页查找证据。尽量包含相似条款、多个必要证据、查无资料三类题。每个 ID 表示一个必要分块，可通过实验的 `evidenceMap` 绑定真实 ID。

```json
{
  "caseKey": "R01",
  "input": {"query": "补证去哪儿，多少钱？", "metadataFilter": {"campus":"东区"}},
  "expected": {"retrieval": {"mode":"ANSWERABLE", "evidenceIds":["site","fee"]}}
}
```

- `ANSWERABLE` 需要非空证据。每题按前 K 个结果中不同的正确分块数除以应命中数算召回。重复分块只在第一次得分。报告同时给出 Hit、Precision、MRR 和 nDCG。
- `UNANSWERABLE` 的标准证据留空，单列空返回率和误召回率。索引缺失、异常或未采集不能算正确空返回。
- `NOT_APPLICABLE` 和未标注检索的用例在独立检索时跳过。应用实验对检索和回答分别计分。
- 独立实验只读当前活动索引，使用库策略或本次指定的完整 `policy`。预检会拒绝超出策略容量的 K、停用分块和失效映射。报告的 `plan.effectivePolicy` 保存实际策略。变更策略请在实验中覆盖，避免改动线上配置。重新切分后应核对证据并冻结新版本。

### 工作流与应用

```json
{
  "caseKey": "W01",
  "tags": ["借阅","本科生"],
  "severity": "critical",
  "input": {"query":"借多久？","variables":{"role":"undergraduate"}},
  "expected": {
    "retrieval":{"mode":"ANSWERABLE","nodeKey":"search","evidenceIds":["loan-u"]},
    "app":{
      "status":"SUCCEEDED",
      "outputEquals":{"/days":30},
      "answerContains":["30天"],
      "answerExcludes":["60天"],
      "requiredNodeKeys":["search"],
      "forbiddenTools":["renew"],
      "referenceAnswer":"本科生借期为30天。"
    }
  }
}
```

选择已保存草稿或发布版本。按开始节点的变量类型填写 `input.variables`。实验映射示例中，`question`、`readerType` 是目标变量，`query`、`role` 是来源。提供 `inputMap` 时只映射列出的变量。证据和节点映射为别名到真实 ID。请替换以下示例 ID。

```json
{
  "inputMap":{"question":"query","readerType":"role"},
  "nodeMap":{"search":"knowledge-1"},
  "evidenceMap":{"loan-u":"segment-123"}
}
```

| 要检查的内容 | 断言 |
|---|---|
| 用户看到的答复 | `answerEquals`、`answerContains`、`answerExcludes`。参考答案供人审或裁判使用 |
| 结束节点变量 | `outputEquals` 的键是相对 `outputs` 的 JSON Pointer。数值可配同路径 `outputTolerance`。支持内联 JSON Schema 2020-12，禁止外部引用与正则 |
| 路径、工具与引用 | `branchHandles`、`requiredNodeKeys`、`forbiddenNodeKeys`、`requiredTools`、`forbiddenTools`、`toolCounts`、`toolArguments`、`requireCitation` |
| 耗时与终态 | `maxLatencyMs`、`status`。只检查执行成功或耗时，无法证明业务通过 |

工作流的 HTTP、服务调用、连接器、工具、子 Agent、代码、视频、文档提取节点按节点 ID 提供完整模拟输出，如 `{"renew":{"days":30}}`。Agent 外部工具按工具名填写模拟值。禁止动作检查全部尝试，包括被拦截的动作。只有白名单节点可以执行，未隔离节点会在预检时拒绝。多检索节点请指定用例的 `nodeKey` 或计划的 `retrievalNodeId`，动态选库要配置 `datasetIds` 许可列表。报告取该次运行实际返回的证据。

### Chatflow 和 Agent 多轮脚本

```json
{
  "caseKey":"D01",
  "input":{"turns":["我想续借。"],"query":"编号是 C21。"},
  "expected":{"app":{
    "priorTurns":[{"answerContains":["编号"],"forbiddenTools":["renew"]}],
    "answerContains":["C21"],
    "toolCounts":{"renew":1}
  }}
}
```

`input.turns` 按顺序执行 1 至 8 个先行问题，再发出最终的 `query`。可用 `input.messages` 预置 user 和 assistant 对话。每次重复使用独立会话，按实际回复构造后续历史，目标是否使用历史取决于其记忆设置。`priorTurns` 可选，提供时与先行问题等长。全局禁止工具、禁止节点对所有轮次生效，其他顶层内容断言及检索指标看最终轮，整体延迟计入先行轮次。离线记录用同序 `priorTurns` 传入各轮观测。

Chatflow 在隔离的工作流引擎上运行，Agent 使用隔离 AgentScope。该结果不覆盖完整的外部聊天网关、长期记忆、附件、自定义运行时、子智能体委派或审批续跑。

## 怎么判断可靠性

预检校验权限、目标、变量、证据、模拟动作、快照和预算，不触发模型。点击开始后，真实检索、工作流模型、Agent 和裁判都可能计费。默认每题执行一次，最多重复 10 次。每个问题轮次算一次目标调用，每条完整观测最多一次裁判调用，费用还取决于目标内部的模型和工具循环。默认调用上限 1000，显式填 0 时只允许不调用裁判的离线评分。

- **看分母**。主通过率为通过数除以计划数。执行成功、已判定、未判定、关键失败分别统计。可展开查看每个指标的实测数与适用数、重复实验的全部通过率和结果翻转率，以及上报的延时、用量。缺少计量不代表免费。
- **看配对**。基线与候选按用例编号及重复序号配对。评测集版本、K、重复次数、应用或库、索引环境、输入和证据映射、评分规则、模拟响应与裁判应一致。比较支持更换应用版本、节点 ID 和同库检索策略。未确认基线或缺少完整结果时仅作探索。通过率差值的 95% 区间按用例分组重采样。
- **看判分依据**。禁止动作或关键失败会阻断。证据不足、未完成或样本量不足会要求复核。人工裁定保留原始判分和理由，禁止动作缺失证据或关键失败无法直接人工放行。已确认的基线不可复核。报告分别计算自动判分、模型裁判与末次人工复核的一致数和可比数，复核样本的选择会影响这个比例。
- **看规则**。下例仅展示规则字段。先按实际数据校准，再用相同规则评测两个版本。单题召回门槛只影响独立检索评分，应用可用总体召回下限。关键失败始终优先。

```json
{
  "minCases":100, "caseRecallThreshold":1.0,
  "minRecallAtK":0.90, "minPassRate":0.90,
  "maxPassRateDrop":0.02, "maxRecallDrop":0.02,
  "maxLatencyMs":10000
}
```

**重试和重评** 都会新建实验。重试只重新执行技术错误的用例。重评复用已保存的观测，页面默认关闭裁判，再次勾选才调用原裁判。裁判无工具权限，接收输入、预期和实际输出等数据，默认阈值为 0.8。超时会保留已收到的应用结果，裁判缺失的分数应通过重评或人工复核解决。

## 接口与运行配置

[服务端控制器](../../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/EvaluationController.java) 使用现有管理端身份、租户上下文和 `ApiResponse`。下列路径相对管理 API 的基础地址，演示服务默认为 `/agent-start`。评测集及实验按租户和创建人隔离，读取历史会重新校验目标权限。

| 操作 | 方法与相对路径 |
|---|---|
| 创建、读取和保存草稿 | `POST /eval/sets`、`GET /eval/sets`、`GET /eval/sets/{id}`、`PUT /eval/sets/{id}`。更新传最新 `revision` 和完整草稿 |
| 追加与冻结 | `POST /eval/sets/{id}/imports` 传 `revision` 和 `cases` 或 `jsonl`。向 `POST /eval/sets/{id}/versions` 传 `revision`。响应 `versions[0].id` 是新版本 ID，可通过 `GET /eval/versions/{id}` 读取 |
| 预检 | `POST /eval/targets/contract`、`POST /eval/plans/validate`。计划包含 `name`、`versionId`、`targetType` 及目标配置。RAG 用 `datasetId`，应用用 `appId` 和 `targetVersionId`（默认 `draft`），离线用按用例编号组织的 `observations`，重复时每题传独立记录数组 |
| 执行 | `POST /eval/runs`，提交相同计划和预检返回的 `planHash`，另加唯一的 `requestId`。重复提交原幂等键会返回同一实验 |
| 进度与结果 | `GET /eval/runs`、`GET /eval/runs/{id}`，结束后读 `GET /eval/runs/{id}/items` 或 `GET /eval/runs/{id}/items/{itemId}` |
| 控制 | `POST /eval/runs/{id}/cancel`、`/retry-errors`、`/rescore`。后两项可传 `requestId`。直接调用重评接口时省略 `judge` 会沿用原裁判，传 `"judge":null` 可关闭 |
| 复核与对比 | `POST /eval/items/{id}/reviews` 传 `decision`（PASS 或 FAIL）及 `reason`。通过 `POST /eval/runs/{id}/accept-baseline` 确认基线，再用 `GET /eval/runs/{id}/compare?baselineId=…` 对比 |

[评测模块](../../agentstart-engine/agentstart-evaluation/) 已在 server 中引入。默认自动执行[建表脚本](../../agentstart-engine/agentstart-evaluation/src/main/resources/db/evaluation-schema.sql)，创建七张 `goodle_eval_*` 表。若由运维迁移，请先执行脚本，再关闭自动建表。配置默认值如下。

```yaml
spring-agent:
  evaluation:
    enabled: true
    initialize-schema: true
    parallelism: 3
```

并发为每个服务实例 1 至 16 个批次，同批串行。评测集最多 2000 题，每次实验最多 5000 个用例与重复序号组合。单题超时可配置为 1 到 600 秒。取消会停止派发，但已发请求可能产生费用。服务中断后，创建人下次读取列表或进度时会检查过期任务，保留已完成记录，未完成工作不会自动重放。排查上游运行记录后再决定是否重试。

### 选择性启用发布校验

默认只给发布建议。需要强制校验时，在部署配置中为指定租户和应用绑定已确认的真实直接执行基线。基线、候选及发布人要属于同一管理端账号。以下两个键中的占位符需换成真实 ID。

```properties
spring-agent.evaluation.release.<tenantId>.<appId>.baseline-id=<baselineRunId>
spring-agent.evaluation.release.<tenantId>.<appId>.max-age-hours=24
```

在新建实验时选择该基线并评测已保存草稿。发布服务检查最新绑定该基线的直接执行记录、时效、待发布定义、索引与裁判指纹，并要求正式比较结论为 PASS。重试、重评及离线数据不能替代该记录。校验本身不会发布应用。

CI 也可单独使用[只读检查脚本](../../scripts/check-evaluation.py)。由 CI 的密钥管理注入管理端 `AGENTSTART_TOKEN`，按需设置 `AGENTSTART_TENANT_ID`。脚本只读取两份既有实验与比较结果。它不会重新验证当前草稿是否变化，发布时的快照校验由服务端完成。

```bash
python3 scripts/check-evaluation.py --base-url https://example.com/agent-start \
  --run-id "$CANDIDATE_ID" --baseline-id "$BASELINE_ID"
```

退出码 0 表示允许继续，1 表示评测未通过，2 表示配置或请求错误。建议先从实际故障收集匿名样本，确认参考答案和标准分块，建立独立留出集，再决定正式门槛。
