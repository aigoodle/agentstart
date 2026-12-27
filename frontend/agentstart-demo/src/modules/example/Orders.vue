<script setup lang="ts">
import { PlusOutlined } from '@ant-design/icons-vue'
import { ModulePage, useShell } from '@shell'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { createOrder, filterOrders, money, stages } from './model'
import { useOrders } from './useOrders'

const route = useRoute()
const router = useRouter()
const orders = useOrders()
const canViewDetails = useShell().canOpen('procurement.detail')

// Keep the list filters across detail links, browser back and reload.
const keyword = computed({
  get: () => typeof route.query.q === 'string' ? route.query.q : '',
  set: (q: string) => { void router.replace({ query: { ...route.query, q: q || undefined } }) },
})
const status = computed({
  get: () => stages.find(stage => stage === route.query.status) ?? '',
  set: (status: string) => { void router.replace({ query: { ...route.query, status: status || undefined } }) },
})
const results = computed(() => filterOrders(orders.value, keyword.value, status.value))
const total = computed(() => results.value.reduce((sum, order) => sum + order.quantity * order.unitCents, 0))

const dialog = ref<HTMLDialogElement>()
const draft = ref({ item: '', supplier: '', quantity: '', price: '' })
const error = ref('')
function openForm() {
  draft.value = { item: '', supplier: '', quantity: '', price: '' }
  error.value = ''
  dialog.value?.showModal()
}
function submit() {
  if (!dialog.value?.open) return
  try {
    const order = createOrder(orders.value, draft.value)
    orders.value = [order, ...orders.value]
    dialog.value?.close()
    if (canViewDetails) void router.push({ name: 'procurement.detail', params: { id: order.id } })
    else void router.replace({ name: 'procurement.orders' })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建失败，请重试。'
  }
}
</script>

<template>
  <ModulePage title="采购订单" description="按供应商或物料查找采购单，跟进到货和验收入库。" demo>
    <template #actions>
      <button class="biz-button is-primary" type="button" @click="openForm"><PlusOutlined aria-hidden="true" />新建订单</button>
    </template>
    <div class="biz-toolbar">
      <input v-model="keyword" type="search" class="biz-input" aria-label="搜索采购订单" placeholder="搜索订单号、物料或供应商" />
      <select v-model="status" class="biz-input" aria-label="订单状态">
        <option value="">全部状态</option>
        <option v-for="stage in stages" :key="stage">{{ stage }}</option>
      </select>
    </div>
    <section class="biz-panel" aria-label="采购台账">
      <div v-if="results.length" class="biz-table-wrap">
        <table class="biz-table">
          <thead><tr>
            <th scope="col">订单号</th><th scope="col">采购物料</th><th scope="col">供应商</th>
            <th scope="col" class="number">数量（件）</th><th scope="col" class="number">订单金额</th>
            <th scope="col">状态</th>
          </tr></thead>
          <tbody>
            <tr v-for="order in results" :key="order.id">
              <td>
                <RouterLink v-if="canViewDetails" :to="{ name: 'procurement.detail', params: { id: order.id }, query: route.query }">
                  {{ order.id }}
                </RouterLink>
                <span v-else>{{ order.id }}</span>
              </td>
              <td class="name">{{ order.item }}</td>
              <td class="name">{{ order.supplier }}</td>
              <td class="number">{{ order.quantity }}<span class="unit"> 件</span></td>
              <td class="number">{{ money(order.quantity * order.unitCents) }}</td>
              <td><span :class="{ pending: order.status === '待验收', done: order.status === '已入库' }" class="stage">
                {{ order.status }}
              </span></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="results.length" class="totals" role="status">
        <span>共 {{ results.length }} 笔</span><span>合计 <strong>{{ money(total) }}</strong></span>
      </div>
      <div v-else class="biz-empty">
        <p>{{ orders.length ? '没有符合条件的采购订单' : '暂无采购订单' }}</p>
        <button v-if="keyword || status" type="button" class="biz-button" @click="router.replace({ name: 'procurement.orders' })">
          清空筛选
        </button>
      </div>
    </section>
    <dialog ref="dialog" aria-labelledby="new-order-title">
      <form novalidate @submit.prevent="submit" @input="error = ''">
        <h2 id="new-order-title">新建采购订单</h2>
        <label>物料名称<input v-model="draft.item" class="biz-input" required maxlength="40" autofocus /></label>
        <label>供应商<input v-model="draft.supplier" class="biz-input" required maxlength="40" /></label>
        <div class="amounts">
          <label>采购数量（件）<input v-model="draft.quantity" class="biz-input" inputmode="numeric" required /></label>
          <label>单价（元）<input v-model="draft.price" class="biz-input" inputmode="decimal" required /></label>
        </div>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <footer>
          <button class="biz-button" type="button" @click="dialog?.close()">取消</button>
          <button class="biz-button is-primary" type="submit">创建订单</button>
        </footer>
      </form>
    </dialog>
  </ModulePage>
</template>

<style scoped>
.biz-table .number { text-align: right; }
.biz-table .name { max-width: 18em; overflow-wrap: anywhere; white-space: normal; }
.unit { display: none; }
a { font-weight: 600; }
a:focus-visible { outline: 2px solid var(--ring); outline-offset: 2px; }
.stage { display: inline-flex; align-items: center; gap: 7px; }
.stage::before { content: ''; width: 7px; height: 7px; border-radius: 50%; background: var(--muted-foreground); }
.pending::before { background: #d99216; }
.done::before { background: #18a77a; }
.totals { display: flex; justify-content: space-between; padding: 14px 18px; color: var(--muted-foreground); }
.totals strong { color: var(--foreground); margin-left: 8px; }
dialog { margin: auto; max-width: calc(100% - 24px); width: 430px; color: var(--foreground); background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); padding: 0; }
dialog::backdrop { background: rgb(3 12 27 / 44%); }
form { padding: 22px; display: grid; gap: 16px; }
h2 { font-size: 18px; margin: 0 0 4px; }
label { display: grid; min-width: 0; gap: 6px; }
form .biz-input { width: 100%; min-width: 0; }
.amounts { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 12px; }
.error { color: var(--destructive); margin: 0; }
footer { display: flex; gap: 10px; justify-content: end; margin-top: 6px; }
@media (max-width: 730px) {
  .biz-toolbar input { flex: 1; min-width: min(100%, 200px); }
  .biz-table-wrap .biz-table, .biz-table tbody { display: block; min-width: 0; }
  .biz-table thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .biz-table tbody tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    grid-auto-flow: column;
    grid-template-rows: repeat(3, auto);
    gap: 5px 10px;
    padding: 14px;
    border-bottom: 1px solid var(--border);
  }
  .biz-table tbody tr td { padding: 0; border: none; }
  .biz-table tbody tr td:last-child { grid-area: 1 / 2; text-align: right; }
  .biz-table tbody tr td:nth-child(3) { color: var(--muted-foreground); font-size: 13px; }
  .unit { display: inline; }
  .totals { padding: 14px; }
}
</style>
