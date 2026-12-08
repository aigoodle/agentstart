import { homeContent } from "./home";
import { RobotOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '../../platform/modules';
export default {
  id: 'assistant',
    applicationGroup: { label: "个人助理" },
  homeContent,
  pages: [{ home: { order: 10 }, id: 'assistant', path: '/assistant', label: '个人助理', description: '接住每一项协作，让工作持续向前', icon: <RobotOutlined />, menu: false, load: () => import('./Page') }],
} satisfies WorkspaceModule;
