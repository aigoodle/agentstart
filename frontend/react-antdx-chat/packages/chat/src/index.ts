import metadata from '../package.json';
import { createElement } from 'react';
import { CommentOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';

export { default as AgentSessionProvider } from './SessionProvider';
export { useTaskServices } from './useTaskServices';

export default {
  id: metadata.agentstart.id,
  pages: [{
    id: 'chat', path: '/chat', label: '新建任务', description: '与智能体一起推进工作',
    icon: createElement(CommentOutlined), menu: false,
    load: () => import('./Page'),
  }, { id: 'conversation', path: '/conversation', label: '对话工作空间', description: '对话、创作与每一次修改，都在这里继续', icon: createElement(CommentOutlined), menu: false, load: () => import('./ConversationPage'), actions: () => import('./HeaderActions') }, { id: 'task-record', path: '/tasks/record', label: '任务记录', description: '回看应用操作的输入与结果', icon: createElement(CommentOutlined), menu: false, load: () => import('./Page') }],
} satisfies WorkspaceModule;
