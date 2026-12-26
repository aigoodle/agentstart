<h1 align="center">
  <img src="frontend/react-antdx-chat/apps/workbench/public/favicon.svg" width="36" height="36" alt="">
  AgentStart
</h1>

<p align="center"><strong>基于 Spring Boot 和 AgentScope 的 AI 应用框架</strong></p>

<p align="center">
  <a href="https://github.com/aigoodle/agentstart"><img src="docs/badges/github.svg" alt="GitHub · aigoodle/agentstart"></a>
  <a href="LICENSE"><img src="docs/badges/license.svg" alt="Apache License 2.0"></a>
  <br>
  <a href="pom.xml"><img src="docs/badges/backend.svg" alt="Java 21 · Spring Boot 4.1"></a>
  <a href="frontend/STARTER.md"><img src="docs/badges/frontend.svg" alt="React 19 · Ant Design X · Vue 3"></a>
</p>

<p align="center">
  <a href="#界面预览">界面预览</a> ·
  <a href="#复制前端工程">复制前端工程</a> ·
  <a href="#接入-spring-boot">接入 Spring Boot</a> ·
  <a href="#运行独立服务">运行独立服务</a> ·
  <a href="#技术架构">技术架构</a> ·
  <a href="https://github.com/aigoodle/agentstart/issues">Issues</a>
</p>

- **前端复制源码，按需改页面。** 选用 React 工作台或 Vue 管理端，替换首页、添加业务模块，复用导航和主题。
- **后端引入 Maven 依赖。** 在已有 Spring Boot 服务中注入模型客户端，或独立部署，通过 HTTP 和 SSE 接入。
- **从编排到交付。** 用工作流串联模型、知识库与工具，在工作台交付对话助手、数字人口播和视频生成应用。

![AgentStart 工作台，左侧为最近任务，右侧为创作入口、推荐应用和灵感广场](docs/screenshots/workbench.webp)

## 界面预览

点击缩略图查看大图。截图来自 [React 工作台](frontend/react-antdx-chat/) 和 [Vue 管理端](frontend/agentstart-demo/)，使用内置样片、示例数据和本地模拟的应用参数。实际生成需要配置模型、成果存储并发布对应应用。

| [数字人创作](docs/digital-human.md) · 选形象、写口播、调字幕 | [短剧工坊](docs/short-drama.md) · 编排镜头与时间轴 |
| :--- | :--- |
| [![数字人编辑器中的竖屏人物、口播文案与字幕时间轴](docs/screenshots/thumbs/digital-human.webp)](docs/screenshots/digital-human.webp) | [![短剧制片台中的镜头画面、对白和时间轴](docs/screenshots/thumbs/short-drama.webp)](docs/screenshots/short-drama.webp) |
| **[视频生成](docs/video-chat-workflow.md) · 文生视频与图生视频** | **[图片生成](frontend/react-antdx-chat/modules/studio/) · 参考图、画幅与风格** |
| [![视频创作工作室中的镜头描述、时长和气泡水样片](docs/screenshots/thumbs/video.webp)](docs/screenshots/video.webp) | [![图片创作工作室中的云海巨鲸示例与风格选项](docs/screenshots/thumbs/image.webp)](docs/screenshots/image.webp) |
| **新建任务 · 选择 Agent、技能或创作方式** | **任务中心 · 查看进度、归入项目、继续处理** |
| [![明亮模式的新建任务页与灵感广场](docs/screenshots/thumbs/new-task.webp)](docs/screenshots/new-task.webp) | [![任务中心中的数字人方案导出、图纸复核和排产记录](docs/screenshots/thumbs/tasks.webp)](docs/screenshots/tasks.webp) |
| **我的办公 · 待办事项、申请与日程** | **[工作流编排](docs/short-drama-workflow.json) · 短剧拆镜与合成分支** |
| [![办公概览中的待办事项与截止时间](docs/screenshots/thumbs/office.webp)](docs/screenshots/office.webp) | [![Vue 编排画布中的短剧分支和分镜模型配置](docs/screenshots/thumbs/workflow.webp)](docs/screenshots/workflow.webp) |

**更多管理界面**　[应用工坊](docs/screenshots/applications.webp) · [模型供应商](docs/screenshots/models.webp) · [知识库](docs/screenshots/knowledge.webp) · [消息渠道](docs/screenshots/channels.webp) · [触发器](docs/screenshots/triggers.webp) · [总览驾驶舱](docs/screenshots/overview.webp)

**行业示例**　[图纸特征复核](docs/screenshots/engineering.webp) · [AI SOP 作业拆解](docs/screenshots/ai-sop.webp) · [ERP、MES、APS 等场景及演示范围](frontend/react-antdx-chat/docs/application-scenarios.md)

## 复制前端工程

使用 Node.js 24 和 pnpm 12。以下命令按 Bash 编写，从 GitHub 克隆后，在仓库根目录选择需要的工程。首次导出请使用尚不存在的目标目录。

```bash
git clone https://github.com/aigoodle/agentstart.git
cd agentstart
```

### React 工作台

```bash
node frontend/starter.mjs react ../my-chat --apply
cd ../my-chat
pnpm install --frozen-lockfile
VITE_HOST=127.0.0.1 pnpm dev
```

打开 [工作台](http://127.0.0.1:5073/chat/)，可以先浏览应用和内置素材。要接通对话或生成任务，请先[启动服务](#运行独立服务)并接入登录身份。未连接服务时，编辑器可能提示无法读取应用参数。

**替换首页。** 在 `apps/workbench/product/` 下创建 `HomePage.tsx`，默认导出你的 React 组件。将下面的配置加入同目录 [`config.tsx`](frontend/react-antdx-chat/apps/workbench/product/config.tsx) 的 `product` 对象，保留原路由和菜单。`brand` 和 `logo` 也在这里修改。

```tsx
pages: { home: () => import('./HomePage') },
```

**改业务模块。** 可以直接修改[数字人编辑器](frontend/react-antdx-chat/modules/digital-human/src/Page.tsx)或[图片与视频工作室](frontend/react-antdx-chat/modules/studio/src/Page.tsx)的 `Page.tsx`。新增订单模块时，在 `apps/workbench/product/modules/orders/` 创建 `index.tsx` 和 `Page.tsx`，再到 [`modules.json`](frontend/react-antdx-chat/apps/workbench/modules.json) 注册。参见[模块代码示例](frontend/react-antdx-chat/docs/module-architecture.md)。

**嵌入已有网站。** 只需要侧边助手时，将构建后的 `dist/` 部署到同域 `/chat/`，通过 [`chat-frame.js`](frontend/react-antdx-chat/README.md#宿主项目接入) 在登录时挂载助手，退出时清除会话。

完整工程包含全部示例。开发时可以单独预览数字人模块，发布时可以只打包聊天、内置功能和指定的业务模块。

```bash
pnpm dev:module --module digital-human
# 结束预览后构建
WORKSPACE_MODULES=studio,digital-human pnpm build
```

### Vue 管理端

另开终端，从仓库根目录导出。工程自带 Vue 组件包，模拟模式可独立体验管理页面。

```bash
node frontend/starter.mjs vue ../my-admin --apply
cd ../my-admin
pnpm install --frozen-lockfile
MOCK=true pnpm dev --host 127.0.0.1
```

打开 [管理端](http://127.0.0.1:5173/)，模拟账号为 `admin`，密码为 `123456`。在 [`src/product/config.ts`](frontend/agentstart-demo/src/product/config.ts) 配置品牌和认证。复制 [`src/modules/example/`](frontend/agentstart-demo/src/modules/example/) 后，改写 `Orders.vue`，给 `module.ts` 设置独立的模块 ID、页面名和路径，再到 [`src/product/modules.ts`](frontend/agentstart-demo/src/product/modules.ts) 注册。

> **精简与升级**　首次复制时加 `--minimal` 可去掉业务示例，精简 React 首次安装用 `pnpm install --no-frozen-lockfile`。升级前保留 `starter.lock.json`，从新版仓库对原目标目录运行同一条复制命令，去掉 `--apply` 可先预览。工具会检查框架文件是否被改动，详见[源码基座与升级说明](frontend/STARTER.md)。

## 接入 Spring Boot

在已有 Spring Boot 项目中调用模型，只需引入模型管理模块和 AgentScope 适配器。业务代码直接注入 `ModelClientProvider`，无需启动独立的 AgentStart 服务。

### 安装并声明依赖

使用 JDK 21 和 Maven 3.9+。当前版本为 `0.2.0-SNAPSHOT`，先在仓库根目录把所需模块安装到本地 Maven 仓库。

```bash
mvn -pl :agentstart-model,:agentstart-model-agentscope -am install -DskipTests
```

在宿主的 `pom.xml` 中导入版本管理，再添加两个依赖。已有 `dependencyManagement` 或 `dependencies` 时，将对应条目合并进去。

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.aigoodle</groupId>
            <artifactId>agentstart</artifactId>
            <version>0.2.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.aigoodle</groupId>
        <artifactId>agentstart-model</artifactId>
    </dependency>
    <dependency>
        <groupId>io.aigoodle</groupId>
        <artifactId>agentstart-model-agentscope</artifactId>
        <scope>runtime</scope>
    </dependency>
</dependencies>
```

### 在业务服务里调用模型

1. 使用宿主的 JDBC 驱动和数据源，执行 [`db/model-schema.sql`](agentstart-foundation/agentstart-model/src/main/resources/db/model-schema.sql) 初始化模型表。为 `spring-agent.model.encryption-secret` 设置独立密钥。
2. 通过 [`ModelService.register`](agentstart-foundation/agentstart-model/src/test/java/io/aigoodle/model/service/ModelServiceIntegrationTest.java) 注册供应商、模型名和凭证，保存返回的模型 ID。
3. 在 Spring 扫描路径下创建 `AssistantService.java`。从服务端登录上下文取得 `tenantId`，将上一步返回的 ID 传给 `modelId`。

```java
import io.aigoodle.model.runtime.ModelClientProvider;
import org.springframework.stereotype.Service;

@Service
public record AssistantService(ModelClientProvider models) {
    public String ask(String tenantId, String modelId, String question) {
        return models.getModelClient(tenantId, modelId)
            .prompt().user(question).call().content();
    }
}
```

流式响应可将 `.call().content()` 换成 `.stream()`，返回类型改为 `Flux<ChatResponse>`。调用已发布的智能体可使用 [`AgentClient`](docs/platform-ai-contracts.md#业务接入)。

<details>
<summary>在宿主中装配 Agent 运行时和 Web 接口</summary>

[综合 Starter](agentstart-access/agentstart-spring-boot-starter/pom.xml) 引入运行时、管理 API、对话接口与计量模块。当前版本还需要补齐渠道、触发器及存储实现。以 MinIO 为例，在仓库根目录执行以下命令。

```bash
mvn -pl :agentstart-spring-boot-starter,:agentstart-channel,:agentstart-trigger,:agentstart-artifact-minio -am install -DskipTests
```

保留上面的版本管理，将普通依赖换为以下组合。所有模块的 `groupId` 均为 `io.aigoodle`，版本均为 `0.2.0-SNAPSHOT`。

| artifactId | 用途 |
| --- | --- |
| `agentstart-spring-boot-starter` | 使用 `<type>pom</type>` 作为普通依赖引入 |
| `agentstart-channel` | 渠道接入 |
| `agentstart-trigger` | 触发器及其依赖的工作流引擎 |
| `agentstart-artifact-minio` | 使用 `<scope>runtime</scope>`，可按[存储说明](agentstart-context/agentstart-artifact/STORAGE.md)替换实现 |

宿主提供可信的用户和租户身份。参考[建表配置](agentstart-server/src/main/resources/application.yml)加载 `model`、`agent`、`agentscope`、`skill`、`memory`、`observability`、`workflow`、`channel`、`trigger` 对应的 `db/*-schema.sql`。知识库、连接器与媒体插件按需添加，完整组合见 [`agentstart-server/pom.xml`](agentstart-server/pom.xml)。

</details>

## 运行独立服务

准备 PostgreSQL、Redis 和 Python 3.9+。创建数据库并允许应用账号建表。在 `agentstart-server/.env` 填入下列配置，替换示例值。

```dotenv
DB_HOST=127.0.0.1
DB_PORT=5432
DB_NAME=agentstart
DB_USER=agentstart
DB_PASSWORD=替换为数据库密码
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_USERNAME=
AGENT_SECRET=替换为独立生成的至少32位随机密钥
CONNECTOR_SECRET=替换为另一个至少32位随机密钥
```

在仓库根目录构建并启动。启动脚本优先读取上述文件，文件缺失时兼容 `.env.local`，可用 `--env` 指定文件。系统环境变量优先。服务根据 [`application.yml`](agentstart-server/src/main/resources/application.yml) 加载各模块建表脚本。

```bash
mvn -pl agentstart-server -am package -DskipTests
python3 scripts/run-server.py
```

1. 访问[健康检查](http://127.0.0.1:18090/agent-start/health)，确认 `data.status` 为 `up`。可在 [Swagger UI](http://127.0.0.1:18090/swagger-ui.html) 浏览接口。
2. 启动 React 工作台，在管理端目录用 `MOCK=false pnpm dev --host 127.0.0.1` 连接后端。管理端通过 `/chat/` 代理 React 调试界面。两端都可在各自的 `.env.local` 设置 `VITE_AGENT_API_TARGET`。
3. 在「模型供应商」配置凭证并启用模型，进入「应用工坊」创建应用、调试和发布。React 默认助手通过 `VITE_AGENT_APP_CODE` 指定应用编码。可在[调用参数](docs/application-invocation.md)中向用户开放模型和时长选项。

### 让创作页面调用已发布的应用

先配置[成果存储](agentstart-context/agentstart-artifact/STORAGE.md)和对应插件。独立服务默认打包腾讯 COS 实现。若使用 MinIO，构建时增加 `-Partifact-minio`，运行时设置 `ARTIFACT_STORAGE_PROVIDER=minio`。

以下页面路径均以 `/chat/#` 开头，例如 `/chat/#/studio/video`。

| 工作台页面 | 应用与配置 |
| --- | --- |
| 图片创作 `/studio` | 发布 `text2image`，配置[图片生成插件](agentstart-integrations/agentstart-plugins/agentstart-plugin-image/README.md) |
| 文生视频 `/studio/video`、图生视频 `/studio/image-video` | 共用 `text2video`，分别传入镜头描述或首帧，见[视频工作流](docs/video-chat-workflow.md) |
| 数字人 `/digital-human` | 发布 `digital-human`，按[口播流程](docs/digital-human.md)配置配音、人物驱动与字幕合成 |
| 短剧 `/short-drama` | 按[短剧工坊说明](docs/short-drama.md)配置绘图和 FFmpeg 合成，在 React 工程中设置短剧应用 ID |

短剧应用 ID 对应 React 环境变量 `VITE_SHORT_DRAMA_APP_ID`。修改前端环境变量后需重启开发服务器或重新构建。

> **上线前**　关闭 `AGENT_DEMO_ENABLED` 和 `AGENT_DEMO_ALLOW_DEBUG`，接入可信身份，限制跨域来源并替换演示密码与密钥。参见[生产环境启动检查](agentstart-server/src/main/java/io/aigoodle/server/config/ProductionSecretEnvironmentPostProcessor.java)。供应商密钥只保存在服务端。

## 技术架构

| 源码入口 | 主要技术与职责 |
| --- | --- |
| [React 工作台](frontend/react-antdx-chat/) | React 19、Ant Design 6、Ant Design X 2、TypeScript、Vite 8。提供会话、创作编辑器、业务模块与嵌入式助手 |
| [管理端](frontend/agentstart-demo/) · [Vue 组件库](frontend/vue-agentstart/) | Vue 3、Vue Router、Pinia、TypeScript、Vite 8。提供应用设计器、知识库与模型管理页面 |
| [接入层](agentstart-access/) · [独立服务](agentstart-server/) | Spring Boot 4.1.1、WebFlux、Servlet、HTTP/SSE。提供自动配置、管理 API 和 OpenAI / Dify 兼容对话接口 |
| [基础模块](agentstart-foundation/) · [执行引擎](agentstart-engine/) | Java 21、AgentScope Java 2.1.0-beta2。模型适配、工具调用、Agent 运行时、工作流检查点与审批恢复 |
| [知识与上下文](agentstart-context/) | PostgreSQL、Redis、MyBatis-Plus。文档分块、向量检索、重排、记忆与成果存储 |
| [业务集成](agentstart-integrations/) · [可观测性](agentstart-observability/) | 连接器、业务插件、消息渠道、定时与事件触发、链路追踪和模型用量统计 |

### 开发文档

- **接入与扩展**　[模型与 Agent 接口](docs/platform-ai-contracts.md) · [本地模型部署](scripts/local-models/README.md) · [Vue 组件嵌入](frontend/vue-agentstart/README.md) · [工作台模块开发](frontend/react-antdx-chat/docs/module-architecture.md)
- **编排与协作**　[工作流 MCP / CLI](tools/workflow-mcp/README.md) · [Agent 与工作流交接](docs/workflow-agent-handoff.md) · [任务卡与进度事件](docs/workflow-task-cards.md) · [智能组织](docs/organization.md)
- **运行与维护**　[应用评测](docs/evaluation-center/USAGE.md) · [渠道接入](frontend/vue-agentstart/CHANNEL-HUB.md) · [连接器](frontend/vue-agentstart/CONNECTOR-HUB.md) · [迁移记录](MIGRATION.md)

## 参与贡献

欢迎通过 [Issues](https://github.com/aigoodle/agentstart/issues) 提交可复现的问题或讨论功能建议。提交 [Pull Request](https://github.com/aigoodle/agentstart/pulls) 时，请说明改动范围和验证结果。界面变更请附脱敏截图。

按改动范围选择检查命令。前端命令在已安装依赖的工程中运行。

```bash
# 仓库根目录
node --test frontend/starter.test.mjs
mvn -B test
mvn -B spotless:check

# React 工作台
(cd frontend/react-antdx-chat && pnpm check:modules && pnpm test:modules && pnpm build)

# Vue 管理端
(cd frontend/agentstart-demo && pnpm test && pnpm build)
```

## 许可证

AgentStart 使用 [Apache License 2.0](LICENSE)。技术徽章使用 [Simple Icons](https://github.com/simple-icons/simple-icons) 和 [SVG Logos](https://github.com/gilbarbara/logos) 的图标。第三方商标和素材的权利归各自所有者。
