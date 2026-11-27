import { createElement } from 'react';
import { CommentOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '../../platform/modules';

export { default as AgentSessionProvider } from './SessionProvider';
export { useTaskServices } from './useTaskServices';
export const chatComposer = () => import('./Composer');

export default {
  id: 'chat',
  pages: [{
    id: 'chat', path: '/chat', label: '新建任务', description: '与智能体一起推进工作',
    icon: createElement(CommentOutlined), menu: false,
    load: () => import('./Page'),
    footer: chatComposer,
    actions: () => import('./HeaderActions'),
    heading: () => import('./Heading'),
  }],
} satisfies WorkspaceModule;
