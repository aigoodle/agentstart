import { ShoppingCartOutlined } from '@ant-design/icons-vue'
import { defineModule } from '@shell'

export default defineModule({
  id: 'procurement',
  pages: [
    {
      name: 'procurement.orders', title: '采购订单', path: '/procurement/orders',
      group: '采购示例', icon: ShoppingCartOutlined, load: () => import('./Orders.vue'),
    },
    {
      name: 'procurement.detail', title: '订单详情', path: '/procurement/orders/:id',
      group: '采购示例', activeMenu: 'procurement.orders', load: () => import('./Orders.vue'),
    },
  ],
})
