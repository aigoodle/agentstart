import { InboxOutlined } from '@ant-design/icons-vue'
import { defineModule } from '@shell'

export default defineModule({
  id: 'inventory',
  pages: [{
    name: 'inventory.stock', path: '/inventory', title: '库存管理', group: '业务示例',
    icon: InboxOutlined, load: () => import('./Inventory.vue'),
  }],
  dashboard: { page: 'inventory.stock', load: () => import('./Widget.vue') },
})
