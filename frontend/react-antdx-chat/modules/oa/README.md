# 我的办公 · OA 个人工作台

`@agentstart/module-oa` 聚合个人待办、我发起的申请、抄送消息、今日日程与常用服务。流程正文、附件及审批操作仍由企业 OA 承载，与现有 Office 文稿/PPT/Excel 创作模块独立。

## 当前交付

- 独立业务包，工作台应用中心入口和六个功能菜单，支持 URL hash 导航与单模块开发。
- 办公概览、截止事项统计、搜索与类型筛选、申请状态、摘要抽屉、日程、服务入口。
- 办公助手根据当前快照在本地整理待办、申请/报销进度及今天日程，不调用模型。问题和摘要不写入本地存储、知识库或任务中心。
- 明暗主题、彩色分类图标、自适应布局、键盘操作、空状态、首次加载及刷新失败提示；刷新失败保留旧快照并提示可能过期，暂停助手查询。
- 默认使用明确标注的演示数据，按上海时区当天生成。示例人员、部门和事项均为虚构；无真实 OA 地址时说明尚未接入，不模拟办理成功。

```sh
pnpm --filter @agentstart/module-oa dev
pnpm --filter @agentstart/module-oa typecheck
pnpm --filter @agentstart/module-oa test
pnpm --filter @agentstart/module-oa... build
```

## 接入真实 OA

未假定企业 OA 厂商、认证方式或后端地址，本包不包含企业 OA 服务端实现。`OaService` 是接入边界，宿主可实现该接口或使用同源 HTTP 适配器：

```tsx
import { OaWorkspace } from '@agentstart/module-oa/components';
import { createHttpOaService } from '@agentstart/module-oa/service';
import '@agentstart/module-oa/style.css';

// 示例路径，需宿主自行实现。service 应保持引用稳定。
const service = createHttpOaService('/chatapi/oa/me/snapshot');
export default function PersonalOffice() {
  return <OaWorkspace service={service} />;
}
```

`OaWorkspace` 可独立嵌入 React + Ant Design 应用，无需工作台 Provider。`view`、`onViewChange` 支持宿主路由；默认注册的 Page 使用演示服务，真实接入时在该装配位置注入 service。

聚合接口执行会话认证，根据当前用户映射租户及 OA 员工身份；不接受前端任意指定员工访问他人事项。只提供读取接口；HTTP 适配器使用同源会话、`cache: no-store` 和 AbortSignal，不把 OA 密钥交给前端。身份切换须替换 service 引用，组件会取消旧请求并清空旧快照。

返回类型见 `src/types.ts`：

- `mode: 'live'`、`sourceName`、`fetchedAt`（含时区的 ISO 时间）。
- `items`：授权可见的个人事项摘要，含关系、分类、状态、当前节点和可选截止时间、来源地址。
- `events`：个人日程起止时间、地点、类型和可选来源地址。
- `shortcuts`：个人可用服务及来源地址。

HTTP 适配器校验字段、枚举、日期、事件起止范围与重复 ID；失败展示错误，不回退为演示数据。服务端必须按用户授权过滤、最小化返回字段，控制响应缓存并校验来源地址的 OA 域名白名单。前端仅允许 HTTP(S) 跳转，新窗口使用 `noopener noreferrer`。

## 业务边界

不搬运组织通讯录、流程设计器、企业文档库、完整表单、附件或全公司统计。没有内嵌审批、驳回、申请提交和自动催办。打开抄送消息不会更改 OA 已读状态。

OA 待办不自动复制到工作台任务中心；现有任务中心以 Agent 执行记录为主，当前 SDK 无个人计划创建接口。后续如果增加用户主动跟进，应先补充 SDK 能力，再保存必要的来源引用，避免产生两套 OA 完成状态。
