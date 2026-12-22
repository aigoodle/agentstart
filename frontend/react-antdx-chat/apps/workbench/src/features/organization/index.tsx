import { ApartmentOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import { featureMetadata } from '../metadata';
const metadata = featureMetadata('organization');
export default {
  id: metadata.id,
  dependsOn: metadata.dependsOn,
  pages: [{ id: 'organization', path: '/organization', label: '智能组织', description: '与同事沟通、交办任务，管理个人智能体', icon: <ApartmentOutlined />, home: { order: 10 }, load: () => import('./Page') }],
} satisfies WorkspaceModule;
