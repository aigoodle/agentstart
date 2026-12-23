import { BlockOutlined } from '@ant-design/icons-vue'
import { defineModule } from '@shell'

export default defineModule({
  id: 'ui',
  pages: [{
    name: 'UiComponents', path: '/ui', title: 'UI 组件', group: '总控',
    icon: BlockOutlined, load: () => import('./ui.vue'),
  }],
})
