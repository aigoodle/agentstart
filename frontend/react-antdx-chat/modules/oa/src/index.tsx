import { ApartmentOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import metadata from '../package.json';
import cover from './assets/cover.svg';
export default {
  id: metadata.agentstart.id,
  applicationGroup: { label: '我的办公', functions: [
    { id: 'overview', pageId: 'oa', label: '办公概览', search: {} },
    { id: 'pending', pageId: 'oa', label: '待我处理', search: { view: 'pending' } },
    { id: 'applications', pageId: 'oa', label: '我发起的', search: { view: 'applications' } },
    { id: 'copied', pageId: 'oa', label: '抄送我的', search: { view: 'copied' } },
    { id: 'calendar', pageId: 'oa', label: '我的日程', search: { view: 'calendar' } },
    { id: 'services', pageId: 'oa', label: '常用服务', search: { view: 'services' } },
  ] },
  pages: [{ id: 'oa', path: '/oa', label: '我的办公', description: '个人待办、申请进度与今日安排', icon: <ApartmentOutlined />, home: { order: 64 }, application: { cover, category: '日常办公', summary: '与我有关的办公事项，一处查看，有序跟进。', tags: ['个人待办', '申请进度', 'OA'] }, load: () => import('./Page') }],
  homeContent: { starters: [], categories: [{ id: 'oa', label: '个人办公', order: 26 }], banners: [], recommendations: [{ id: 'oa', pageId: 'oa', order: 44, badge: '新应用', taskOrder: 65 }], items: [{ id: 'oa', pageId: 'oa', title: '我的办公', description: '聚合个人待办、申请与日程，让今天的工作更有序。', image: cover, category: 'oa', recommended: true, order: 79 }] },
} satisfies WorkspaceModule;
