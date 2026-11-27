import { RobotOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '../../platform/modules';
export default {
  id: 'assistant',
  pages: [{ id: 'assistant', path: '/assistant', label: '个人助理', description: '接住每一项协作，让工作持续向前', icon: <RobotOutlined />, menu: false, load: () => import('./Page') }],
} satisfies WorkspaceModule;
