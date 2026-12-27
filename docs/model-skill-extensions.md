# 模型扩展与技能包运维

## 模型：先复用传输，再按需扩展

业务层只使用平台的 `ModelClientProvider`、`ModelInstanceResolver`、`SkillResolver`。平台管理端负责租户、目录、凭证、启用和计量；通用注册表持有模型 SPI 和租户查询回调，不访问数据库。AgentScope 协议选择与 SDK 类型转换留在 `agentstart-model-agentscope`。参见[平台契约](platform-ai-contracts.md)。

### 不写供应商 Java 类

部署时可增加以下配置。聊天用后端已安装的协议；模型发现和向量接口按 OpenAI 兼容服务处理。不要把密钥写入 URL 或声明，使用租户凭证管理。

```yaml
spring-agent:
  model:
    providers:
      - name: partner
        label: 企业网关
        base-url: https://gateway.example.org/v1
        protocol: openai
        types: [LLM, TEXT_EMBEDDING]
        models:
          - id: partner-chat
            type: LLM
            context-length: 32768
            features: [STREAM, TOOL_CALL, STREAM_TOOL_CALL]
          - id: partner-vector
            type: TEXT_EMBEDDING
            dimensions: 1024
    capability-overrides:
      - provider: deepseek
        model: deepseek-reasoner
        features: [STREAM]
```

- 注册优先级：有序的 `ModelProvider` Bean → 部署配置 → 内置预设。同名只保留第一项，配置内部重复则启动失败。服务端不再显式引入 OpenAI、Kimi、智谱、自定义兼容四个薄封装；关闭 `register-builtin-providers` 时应自行提供这些声明或显式装配对应 starter。
- 在管理 API 创建租户别名时，`implementationKey` 填已注册的实现键（例如 `openai-compatible`），填写支持类型、凭证结构与独立凭证。通用兼容实现要求凭证含 `apiKey` 和 `baseUrl`。别名不会注册到全局，也不复用其他供应商凭证。注册名称优先于租户别名。此路径用于聊天和向量，不自动产生新的图片、视频或语音实现。
- 模型能力优先级：部署级精确覆盖 → 供应商 `featureOverride`（含声明式模型）→ 已保存标记和历史视觉元数据补全。规则是替换，不是追加。能力声明不会给上游增加能力；上线前须对真实网关验收。目录同步只补缺，不覆盖租户修改，已有行的维度、上下文等需单独核对。
- 专用传输、凭证、图像或视频能力通过 `ModelProvider` Bean 扩展；只换推理后端时提供 `ModelBackend`。不要在 Controller 或工作流中构造 SDK 客户端。

## 技能包：导入、审核、执行

已有数据库先应用 [skill-schema.sql](../agentstart-context/agentstart-skill/src/main/resources/db/skill-schema.sql) 中新增的两条幂等 ALTER。原手工技能仍可编辑。包管理要求可信登录身份，角色为 `ADMIN`、`TENANT_ADMIN` 或 `SKILL_ADMIN`。生产环境务必关掉默认演示身份。

1. 在 Vue 技能中心上传 ZIP、非固实单卷 RAR4、TAR.GZ/TGZ 或仅压缩 SKILL.md 的 GZ。上限 1 MiB，最多 12 个条目。只允许 UTF-8 的 `SKILL.md` 和可选的 `scripts/main.py`，可统一置于一个顶层目录。禁止链接、加密包和其他文件。纯文档也可发布。
2. 描述头最多 4096 字符；`name` 最多 255 字符，`description` 是必填的单行纯文本，最多 1024 字符。省略 `code` 时使用 name；编码为字母开头的 2–100 个英数字、下划线或连字符。指令最多 16384 字符，清单文件不超过 64 KiB。不能从包里申请平台工具。
3. 导入一律生成草稿。管理页面核对摘要、指令、源码后发布；版本冲突需重新审阅。**替换覆盖当前内容，不保留历史包**，要求同编码且自动退回草稿。停用后不可执行。普通列表和 Agent 提示词不含源码，Agent 加载技能不会自动运行脚本。
4. 有脚本且已发布时可显式点击“沙箱运行”。入口限 48 KiB 的 Python 源码，用标准输入读取最多 8 KiB 的文本。不要输入凭证或敏感数据。源码和输入经 Base64 编码随执行请求传递，不是加密；避免网关记录请求正文或参数。

```markdown
---
code: weekly-report
name: 周报检查
description: 检查周报是否包含本周进展
---
核对每一项进展，列出缺失信息。
```

可选的 `scripts/main.py`：

```python
import sys

report = sys.stdin.read()
print("包含进展" if "进展" in report else "缺少进展")
```

## OpenSandbox 部署要求

默认关闭，无本机执行兜底。只有已接入可信身份、部署专用沙箱网关后才启用。下面是配置模板，不会自动部署服务。

```yaml
spring-agent:
  demo:
    enabled: false
  skill:
    opensandbox:
      enabled: true
      origin: https://sandbox-control.example.org
      ingress: https://sandbox-execd.example.org
      api-key: ${OPENSANDBOX_API_KEY}
      image: ${OPENSANDBOX_PYTHON_IMAGE}
```

- 对照 [生命周期 API](https://github.com/opensandbox-group/OpenSandbox/blob/main/specs/sandbox-lifecycle.yml)、[出网策略](https://github.com/opensandbox-group/OpenSandbox/blob/main/specs/egress-api.yaml)、[execd API](https://github.com/opensandbox-group/OpenSandbox/blob/main/specs/execd-api.yaml) 配置服务。控制面使用 `/v1/sandboxes`，数据面要求端口 44772 的发现结果与固定 ingress 同源，支持路径或头路由、原生 argv、uid/gid、SSE 终态。非本机地址必须 HTTPS。
- 每次创建独占实例，申请 500m CPU、256 MiB 内存、90 秒 TTL。执行前要求出网策略为 `deny_all`、`dns+nft`、默认拒绝且规则列表为空；不能确认时拒绝运行。镜像应固定摘要、含 python3 与 tail、允许 UID/GID 65534、无宿主挂载及业务密钥。沙箱服务端另行限制进程数、磁盘和租户配额。
- 每服务实例最多同时执行 4 次；脚本限时 10 秒，单次 HTTP 响应限制 64 KiB（含事件封装）。成功、失败及超时均尝试删除，删除失败依靠 TTL 回收。先在隔离环境验收输入输出、超时、断流、禁止出网和实例回收。仓库测试使用本地模拟 HTTP 服务，不等价于真实部署验收。

## 格式化

在仓库根目录传入文件列表。Java 复用根 POM 的 Spotless/Palantir；Vue、TS 使用固定版本 Prettier，首次运行需有 npm 缓存或联网，可通过 `PRETTIER_BIN` 指向已安装的可执行文件。

```bash
bash scripts/format-changes.sh apply frontend/vue-agentstart/src/client/skills.ts
bash scripts/format-changes.sh check frontend/vue-agentstart/src/client/skills.ts
```
