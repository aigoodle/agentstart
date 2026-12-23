import {
  ApiOutlined,
  BuildOutlined,
  AuditOutlined,
  AppstoreOutlined,
  CloudServerOutlined,
  DashboardOutlined,
  DatabaseOutlined,
  DeploymentUnitOutlined,
  ExperimentOutlined,
  HistoryOutlined,
  ThunderboltOutlined,
  ToolOutlined,
} from '@ant-design/icons-vue'
import { defineModule } from '@shell'
import EvaluationOverlay from './EvaluationOverlay.vue'

export default defineModule({
  id: 'agentstart',
  provider: EvaluationOverlay,
  pages: [
    {
      name: 'Overview', path: '/overview', title: '总览驾驶舱', group: '总控', icon: DashboardOutlined,
      load: () => import('./views/overview.vue'),
    },
    {
      name: 'AgentApps', path: '/apps', title: '应用工坊', group: '智能体编排', icon: AppstoreOutlined,
      load: () => import('./views/apps.vue'),
    },
    {
      name: 'Evaluations', path: '/evaluations', title: '评测中心', group: '智能体编排', icon: AuditOutlined,
      load: () => import('./views/evaluations.vue'),
    },
    {
      name: 'AgentChat', path: '/apps/:id/chat', title: '对话调试', group: '智能体编排', activeMenu: 'AgentApps',
      load: () => import('./views/chat.vue'),
    },
    {
      name: 'KnowledgeList', path: '/knowledge', title: '知识库', group: '知识与模型', icon: DatabaseOutlined,
      load: () => import('./views/knowledge.vue'),
    },
    {
      name: 'Memory', path: '/memory', title: '记忆管理', group: '知识与模型', icon: HistoryOutlined,
      load: () => import('./views/memory.vue'),
    },
    {
      name: 'ModelList', path: '/model', title: '模型供应商', group: '知识与模型', icon: CloudServerOutlined,
      load: () => import('./views/model.vue'),
    },
    {
      name: 'ConnectorHub', path: '/connectors', title: 'Connector 中心', group: '生态扩展', hidden: true,
      load: () => import('./views/connectors.vue'),
    },
    {
      name: 'MyRobots', path: '/robots', title: '我的机器人', group: '生态扩展', hidden: true,
      load: () => import('./views/robots.vue'),
    },
    {
      name: 'Channels', path: '/channels', title: '渠道接入', group: '生态扩展', icon: DeploymentUnitOutlined,
      load: () => import('./views/channels.vue'),
    },
    {
      name: 'Plugins', path: '/plugins', title: '插件市场', group: '生态扩展', icon: BuildOutlined,
      load: () => import('./views/plugins.vue'),
    },
    {
      name: 'Mcp', path: '/mcp', title: 'MCP 服务', group: '生态扩展', icon: ApiOutlined,
      load: () => import('./views/mcp.vue'),
    },
    {
      name: 'Skills', path: '/skills', title: '技能中心', group: '生态扩展', icon: ExperimentOutlined,
      load: () => import('./views/skills.vue'),
    },
    {
      name: 'Tools', path: '/tools', title: '工具列表', group: '生态扩展', icon: ToolOutlined,
      load: () => import('./views/tools.vue'),
    },
    {
      name: 'Triggers', path: '/triggers', title: '触发器', group: '生态扩展', icon: ThunderboltOutlined,
      load: () => import('./views/triggers.vue'),
    },
  ],
})
