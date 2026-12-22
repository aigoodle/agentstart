# vue-agent-start

面向 `spring-agent-start` 的 Vue 3 组件库，提供模型供应商、知识库、记忆管理、智能体应用与对话页面。

## 安装

```bash
pnpm add vue-agent-start
```

宿主项目只需要提供 Vue、Pinia、Vue Router 和图标包等轻量 peer dependencies，具体版本范围见 `package.json`。组件库不再依赖或捆绑 Ant Design Vue。

组件库的 UI 基座使用本地 shadcn-vue 源码和 Reka UI，覆盖按钮、输入框、选择器、开关、卡片、表单、Dialog、Sheet、表格、Tooltip、Popover、Tabs 和 Sonner 消息等。现有 `Button/Input/Select/Modal/Drawer` 和 `A*` 全局组件通过适配层保留调用方式。内部样式由 Tailwind CSS v4 在发布阶段编译，使用方不需要安装或配置 Tailwind。安装 `AgentStartPlugin` 时会自动注册；也可以单独安装：

```ts
import { AgentStartUi } from 'vue-agent-start';
import 'vue-agent-start/style.css';

app.use(AgentStartUi);
```

主题使用 shadcn 语义令牌，并与现有 `--as-*` CSS 变量同步。构建入口不包含 Tailwind Preflight，因此不会重置宿主项目的原生标签，也不会修改 Element Plus、Naive UI 或其他组件库主题。

组件库同时内置明亮/暗黑、普通/科技感两组外观开关，Drawer、Modal 和通用 `.hud-panel` 的 HUD 外框及导轨也包含在发布样式中，不依赖 demo 项目。完整参数、运行时切换及 CSS 变量说明见 [APPEARANCE.md](./APPEARANCE.md)。

## 推荐：全局配置

在创建 Vue 应用时安装 `AgentStartPlugin`。`apiBase` 和 `headers` 会被所有顶层组件继承：

```ts
import { createApp } from 'vue';
import { AgentStartPlugin } from 'vue-agent-start';

import App from './App.vue';
import { useAccessStore } from './stores/access';

const app = createApp(App);

// 需要先安装 Pinia，确保 store 可以使用。
app.use(pinia);

const accessStore = useAccessStore();

app.use(AgentStartPlugin, {
  apiBase: '/api',
  appearance: {
    theme: 'dark',
    visual: 'tech',
    primaryColor: '#00ccff',
  },
  headers: () => {
    const token = accessStore.accessToken;
    return token
      ? { Authorization: `Bearer ${token}` }
      : {};
  },
});

app.mount('#app');
```

推荐给 `headers` 传函数。函数会在每次 HTTP 请求前执行，登录、刷新 Token 或退出后不需要重新挂载组件。

完成全局配置后，页面无需重复传递请求参数：

```vue
<script setup lang="ts">
import {
  AgentAppsPage,
  AgentChatPage,
  KnowledgeApp,
  ProviderApp,
} from 'vue-agent-start';
</script>

<template>
  <ProviderApp />
  <KnowledgeApp />
  <AgentAppsPage />
  <AgentChatPage :agent-id="agentId" />
</template>
```

例如 `ProviderApp` 发起的请求：

```text
GET /api/agent-start/models/grouped-by-type
Authorization: Bearer <当前 token>
```

## 记忆管理

在演示项目的「知识与模型 → 记忆管理」打开 `/memory`。使用真实服务时需要更新后端。仅在本地预览模拟数据时，可在 `frontend/agentstart-demo` 运行 `MOCK=true pnpm dev`。

```vue
<script setup lang="ts">
import { MemoryHubApp } from 'vue-agent-start/memory-hub';
import 'vue-agent-start/style.css';
</script>

<template>
  <MemoryHubApp />
</template>
```

组件继承全局客户端或插件配置，也可传入实现 `MemoryNamespace` 的 `api`。默认使用 `client.memory.owners` 和 `client.memory.search`，分别调用 `POST /agent-start/memories/owners` 和 `POST /agent-start/memories/search`。两个接口都只读，按登录租户隔离。宿主需要提供可信的管理员身份（`TENANT_ADMIN` 或 `ADMIN`）。演示服务使用固定管理员身份，生产环境应关闭演示身份并接入实际鉴权。

- 用户列表来自平台有效记忆和会话记录。按用户 ID 选人，再按内容、应用 ID、会话 ID 或事实键做关键词匹配。检索不调用模型，也不累加召回次数。
- 「全部记忆」包含有效短期、长期记忆。会话原文单列。点击记录可核对同一用户、应用和会话下的原文及记忆。工作记忆、已删除和已过期的记录不展示。
- 「待核对」列出平台记录的内容、来源或到期时间问题。它不能证明所有对话都已写入记忆。是否启用记忆、过期清理、事实提取规则都会影响数量。
- AgentScope 长期记忆包含可关联应用的 `MEMORY.md` 和每日记录，逐文档计数，不归入单个会话。每次最多检查该用户最近的 64 个应用、128 份文档和 2 MiB 内容。读取受限时页面会提示。服务需挂载对应工作区。

## 局部配置与覆盖

组件仍支持独立使用。`headers` 可以是静态对象，也可以是同步或异步函数：

```vue
<script setup lang="ts">
import { ProviderApp } from 'vue-agent-start';

const headers = async () => ({
  Authorization: `Bearer ${await getAccessToken()}`,
});
</script>

<template>
  <ProviderApp api-base="/gateway" :headers="headers" />
</template>
```

配置优先级如下：

1. 组件的 `api-base` 覆盖全局 `apiBase`。
2. 全局 Header 与组件 Header 合并。
3. Header 同名时，组件 Header 覆盖全局 Header。
4. 未配置 `apiBase` 时默认使用 `/api`。

租户应由宿主后端根据登录凭证解析，不应把浏览器传入的 Header 当作授权依据。只有旧网关需要
租户提示且会使用认证结果覆盖它时，才显式启用兼容模式：

```ts
createAgentStartClient({
  getAccessToken: () => getToken(),
  getTenant: () => currentTenantId.value,
  sendTenantHeader: true,
});
```

## 流程 Agent 的动态 Skill 和知识库

在开始节点定义 `skills`、`datasets` 参数，再点击 Agent 配置中 Skill、知识库标题旁的虚线“＋”框，选择对应参数。运行时可传单个字符串或字符串数组：

```ts
await client.workflows.runGraph({
  appId,
  graph,
  data: { skills: ['sales-report', 'skill-id'], datasets: ['dataset-id'] },
});
```

Skill 支持系统内已发布技能的 ID 或编码；知识库使用 ID。参数值与面板固定选择合并去重；仅使用参数时，将固定列表留空。知识库仍可配置检索提示词和检索次数。

图中的 Agent 节点配置分别保存 `skillIdsVariable: '{{#start.skills#}}'` 和 `datasetIdsVariable: '{{#start.datasets#}}'`（`start` 替换为实际开始节点 ID），也可选择上游节点输出。空字符串或空数组表示不追加资源；缺少绑定参数或参数类型错误时，节点执行失败并报告原因。资源查找沿用租户隔离。

## 轻量 aigoodle 入口

只使用模型、知识库、智能体列表和对话页面时，可以使用轻量入口，避免引入完整工作流设计器入口：

```ts
import {
  AgentStartPlugin,
  ProviderApp,
  KnowledgeApp,
  AgentAppsPage,
  AgentChatPage,
} from 'vue-agent-start/aigoodle';
```

全局配置方法和覆盖规则与根入口完全相同。

## 不使用 Vue 插件

框架无关或需要自行控制请求时，可以直接创建 Client：

```ts
import { createAgentStartClient } from 'vue-agent-start/client';

const client = createAgentStartClient({
  baseUrl: '/api',
  headers: () => ({
    Authorization: `Bearer ${getToken()}`,
  }),
});

const models = await client.models.list();
```

## 可持久化 Agent Run 检查器

`AgentRunTimeline` 同时适用于原生 Runtime 和 Spring AI Alibaba 等可选扩展。它消费统一的
`/agent-runs` 协议，展示有序事件、运行耗时以及不可变的请求、Agent 定义和响应快照，并提供审批、
取消和刷新能力，但不接管宿主路由或认证。

```vue
<AgentRunTimeline
  ref="runInspector"
  :client="agentStart.runs"
  :run-id="runId"
  :event-types="['TOOL_STARTED', 'TOOL_SUCCEEDED', 'RUN_FAILED']"
  @event-selected="openEnterpriseAudit"
>
  <template #approval="{ approval, approve, deny, acting }">
    <EnterpriseApprovalCard
      :approval="approval"
      :disabled="acting"
      @approve="approve"
      @deny="deny"
    />
  </template>
</AgentRunTimeline>
```

组件提供 `header`、`approval`、`event`、`empty`、`actions` slots，宿主可以接入自己的 RBAC、
审批流程、审计展示和设计系统。模板 ref 暴露 `refresh()`、`cancel()`、`snapshot` 和 `events`。
组件不会要求浏览器选择可信租户，租户身份仍由宿主认证上下文在服务端确定。

## shadcn-vue UI

新页面推荐直接组合 `Ui*` 组件，现有页面可以继续使用适配 API：

```vue
<script setup lang="ts">
import { ref } from 'vue';
import { UiButton, UiCard, UiCardContent, UiInput, UiNativeSelect, Modal } from 'vue-agent-start';
const name = ref('');
const provider = ref(1);
const open = ref(false);
</script>

<template>
  <UiCard><UiCardContent>
    <UiInput v-model="name" placeholder="名称" />
    <UiNativeSelect v-model="provider" :options="[{ value: 1, label: 'OpenAI' }]" />
    <UiButton @click="open = true">编辑</UiButton>
  </UiCardContent></UiCard>
  <Modal v-model:open="open" title="编辑设置">{{ name }}</Modal>
</template>
```

`UiSelect` 是原生 shadcn 组合式 Root，应搭配 `UiSelectTrigger/UiSelectContent/UiSelectItem`。
`UiNativeSelect` 是面向旧页面的选择器，支持 options、原 `<option>` 插槽、数字值、multiple、tags 和原生 change 事件。
现有 `Select` 仍使用 `v-model:value`，其 change 回调收到选中值。
`UiInput/UiTextarea` 支持 `v-model`；现有 `Input/Textarea` 支持 `v-model:value`。

源码位于 `src/ui/shadcn`，`components.json` 使用独立的 `@ui` 别名，避免占用工作流的 `@`。
添加组件时使用 `pnpm dlx shadcn-vue@latest add <name>`，审核生成代码并沿用语义令牌。
新增页面不要再复制原生按钮、输入框、弹窗或下拉框的完整实现。
演示项目 `/ui` 页面覆盖表单、按钮、数字选择、tags、动态表单、嵌套 Dialog/Sheet 和主题切换。

`message.success/error/warning/info/loading` 由 Sonner 渲染；`Modal.confirm/info` 由 Dialog 渲染，不再调用浏览器原生提示框。

组件库内部显式绑定本地 shadcn 适配组件，不受宿主 `A*` 全局组件注册影响；全局注册入口继续保留供旧页面使用。

### 公共目录 Card

应用、知识库、渠道、MCP、工具、技能、插件、连接器和模型目录统一使用 `src/ui` 导出的 `Card`，底层组合 shadcn-vue Card。
结构、密度、主题及插槽边界见 [公共 Card 约定](src/ui/README.md)。页面不得重新覆盖公共 Card 的内部布局。
