import { ToolOutlined } from '@ant-design/icons-vue'
import { defineModule } from '@shell'

export default defineModule({
  id: 'tickets',
  pages: [{
    name: 'tickets.board', path: '/tickets', title: '工单看板', group: '业务示例',
    icon: ToolOutlined, load: () => import('./Board.vue'),
  }],
  dashboard: { page: 'tickets.board', load: () => import('./Widget.vue') },
})
