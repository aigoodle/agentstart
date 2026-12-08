import { featureMetadata } from '../metadata';
const metadata = featureMetadata('assistant');
import { homeContent } from "./home";
import { RobotOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
export default {
  id: metadata.id,
    applicationGroup: { label: "个人助理" },
  homeContent,
  pages: [{ home: { order: 10 }, id: 'assistant', path: '/assistant', label: '个人助理', description: '接住每一项协作，让工作持续向前', icon: <RobotOutlined />, menu: false, load: () => import('./Page') }],
} satisfies WorkspaceModule;
