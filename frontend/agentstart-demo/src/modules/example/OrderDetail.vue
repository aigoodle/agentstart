<script setup lang="ts">
import { ArrowLeftOutlined, CheckCircleFilled } from '@ant-design/icons-vue'
import { ModulePage } from '@shell'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { advanceOrder, money, stages } from './model'
import { useOrders } from './useOrders'

const route = useRoute()
const orders = useOrders()
const order = computed(() => orders.value.find(row => row.id === route.params.id))
function advance() {
  const current = order.value
  if (!current || current.status === '已入库') return
  orders.value = orders.value.map(row => row.id === current.id ? advanceOrder(row) : row)
}
</script>

<template>
  <ModulePage title="订单详情" :description="order?.id" demo>
    <template #actions>
      <RouterLink class="biz-button" :to="{ name: 'procurement.orders', query: route.query }">
        <ArrowLeftOutlined aria-hidden="true" />返回订单列表
      </RouterLink>
    </template>
    <section v-if="order" class="biz-panel receipt">
      <ol aria-label="订单进度">
        <li v-for="(stage, index) in stages" :key="stage" :aria-current="stage === order.status ? 'step' : undefined">
          <CheckCircleFilled aria-hidden="true" v-if="index < stages.indexOf(order.status)" />
          <span v-else>{{ index + 1 }}</span>{{ stage }}
        </li>
      </ol>
      <dl>
        <div><dt>采购物料</dt><dd>{{ order.item }}</dd></div>
        <div><dt>供应商</dt><dd>{{ order.supplier }}</dd></div>
        <div><dt>采购数量</dt><dd>{{ order.quantity }} 件</dd></div>
        <div><dt>单价</dt><dd>{{ money(order.unitCents) }}</dd></div>
        <div><dt>订单金额</dt><dd>{{ money(order.quantity * order.unitCents) }}</dd></div>
      </dl>
      <footer aria-live="polite">
        <template v-if="order.status === '待到货'">
          <span>收到整批物料后，确认到货。</span>
          <button class="biz-button is-primary" type="button" @click="advance">确认到货</button>
        </template>
        <template v-else-if="order.status === '待验收'">
          <span>请核对 {{ order.quantity }} 件{{ order.item }}，验收合格后整单入库。</span>
          <button class="biz-button is-primary" type="button" @click="advance">验收入库</button>
        </template>
        <strong v-else><CheckCircleFilled aria-hidden="true" /> 订单已完成入库</strong>
      </footer>
    </section>
    <div v-else class="biz-panel biz-empty">未找到该订单，请返回列表核对单号。</div>
  </ModulePage>
</template>

<style scoped>
.receipt { max-width: 800px; padding: clamp(16px, 3vw, 32px); }
ol { list-style: none; display: flex; align-items: center; margin: 0 0 16px; padding: 0; }
li { display: flex; align-items: center; gap: 7px; white-space: nowrap; color: var(--muted-foreground); }
li + li { flex: 1; }
li + li::before { content: ''; height: 1px; flex: 1; background: var(--border); margin: 0 6px 0 12px; }
li span:not(.anticon) { border-radius: 50%; width: 20px; text-align: center; line-height: 20px; background: var(--muted); font-size: 12px; }
li[aria-current] { color: var(--as-highlight); font-weight: 600; }
li[aria-current] span { background: var(--primary); color: var(--primary-foreground); }
.anticon { color: var(--as-highlight); }
dl { margin: 24px 0; font-variant-numeric: tabular-nums; border-top: 1px solid var(--border); }
dl div, footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
dl div { padding: 15px 0; border-bottom: 1px solid var(--border); }
dt { flex: none; color: var(--muted-foreground); }
dd { margin: 0; text-align: right; overflow-wrap: anywhere; }
div:last-child dd { font-size: 20px; font-weight: 600; }
footer { flex-wrap: wrap; overflow-wrap: anywhere; }
@media (max-width: 530px) {
  li { font-size: 12px; gap: 4px; }
  li + li::before { margin: 0 3px; }
}
</style>
