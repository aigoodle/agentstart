<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { HistoryOutlined, InboxOutlined } from '@ant-design/icons-vue'
import { ModulePage } from '@shell'
import { isLow, recordMovement, type Material } from './model'
import { useInventory } from './stock'
import StockLevel from './StockLevel.vue'

const stock = useInventory()
const history = ref(false)
const query = ref('')
const lowOnly = ref(false)
const lowCount = computed(() => stock.value.items.filter(isLow).length)
const matches = (item: Material) =>
  [item.name, item.sku, item.bin].some(field => field.toLowerCase().includes(query.value.trim().toLowerCase()))
const items = computed(() => stock.value.items.filter(item => matches(item) && (!lowOnly.value || isLow(item))))
const records = computed(() => stock.value.movements.map(row => ({
  ...row, item: stock.value.items.find(item => item.sku === row.sku)!,
})).filter(row => matches(row.item)))
const timeFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'short' })

const dialog = ref<HTMLDialogElement>()
const sku = ref('')
const material = computed(() => stock.value.items.find(item => item.sku === sku.value))
const operation = ref<'入库' | '出库'>('入库')
const quantity = ref('')
const note = ref('')
const error = ref('')
const message = ref('')

async function edit(item: Material, action: '入库' | '出库') {
  sku.value = item.sku
  operation.value = action
  quantity.value = note.value = error.value = message.value = ''
  await nextTick()
  dialog.value?.showModal()
}

function submit() {
  if (!material.value || !dialog.value?.open) return
  const { name, unit } = material.value
  const amount = Number(quantity.value)
  try {
    stock.value = recordMovement(stock.value, sku.value, operation.value, amount, note.value)
    message.value = `${name}已${operation.value} ${amount} ${unit}，结存 ${material.value.quantity} ${unit}。`
    dialog.value.close()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '登记失败，请重试。'
  }
}
</script>

<template>
  <ModulePage title="库存管理" demo
    :description="history ? '出入库流水按时间倒序排列，保留最近 100 笔。' : '按库位查看物料，进度条中央的竖线代表安全库存。'">
    <template #actions>
      <button class="biz-button" @click="history = !history; message = ''; query = ''">
        <InboxOutlined aria-hidden="true" v-if="history" /><HistoryOutlined aria-hidden="true" v-else />
        {{ history ? '返回库存' : '出入库流水' }}
      </button>
    </template>

    <div class="biz-toolbar">
      <input v-model="query" type="search" class="biz-input search" aria-label="搜索物料" placeholder="搜索物料、编码或库位" />
      <div v-if="!history" class="filters" role="group" aria-label="库存筛选">
        <button :aria-pressed="!lowOnly" @click="lowOnly = false">全部物料 {{ stock.items.length }}</button>
        <button :aria-pressed="lowOnly" @click="lowOnly = true">待补货 {{ lowCount }}</button>
      </div>
    </div>
    <p v-if="message" class="notice" role="status">{{ message }}</p>

    <section v-if="!history && items.length" class="biz-panel stock-grid" aria-label="物料库存">
      <div class="stock-row headings" aria-hidden="true">
        <span>物料 / 编码</span><span>库位</span><span>现有 / 安全量</span><span>库存水位</span><span>登记</span>
      </div>
      <div v-for="item in items" :key="item.sku" class="stock-row">
        <div class="identity"><strong>{{ item.name }}</strong><small>{{ item.sku }}</small></div>
        <span class="bin">{{ item.bin }}</span>
        <div class="numbers"><b>{{ item.quantity }}</b> / {{ item.safety }} {{ item.unit }}</div>
        <div class="indicator">
          <StockLevel :item="item" />
          <span v-if="isLow(item)" class="deficit">缺 {{ item.safety - item.quantity }} {{ item.unit }}</span>
          <span v-else>达标</span>
        </div>
        <div class="operations" role="group" :aria-label="item.name">
          <button class="biz-button" @click="edit(item, '入库')">入库</button>
          <button class="biz-button" :disabled="!item.quantity" @click="edit(item, '出库')">出库</button>
        </div>
      </div>
    </section>

    <section v-else-if="history && records.length" class="biz-panel" aria-label="出入库流水">
      <div v-for="(row, index) in records" :key="index" class="record">
        <div class="identity">
          <strong>{{ row.item.name }}</strong>
          <small>{{ row.sku }} · {{ row.item.bin }}</small>
        </div>
        <div class="change">
          <strong :class="{ deficit: row.delta < 0 }">{{ row.delta > 0 ? '入库 +' : '出库 ' }}{{ row.delta }} {{ row.item.unit }}</strong>
          <small>结存 {{ row.balance }} {{ row.item.unit }}</small>
        </div>
        <span class="note">{{ row.note || '无备注' }}</span>
        <time>{{ timeFormat.format(row.time) }}</time>
      </div>
    </section>
    <div v-else class="biz-panel biz-empty">
      <p v-if="history && !stock.movements.length">暂无流水，登记入库或出库后可在这里查看。</p>
      <p v-else-if="!query && lowOnly && !history">所有物料均已达到安全库存。</p>
      <p v-else>没有符合条件的物料。</p>
      <button class="biz-button" @click="history = false; query = ''; lowOnly = false">查看全部物料</button>
    </div>

    <dialog ref="dialog" aria-labelledby="movement-title">
      <form v-if="material" novalidate @submit.prevent="submit">
        <h2 id="movement-title">{{ operation }}登记</h2>
        <div class="details">
          <strong>{{ material.name }} · {{ material.bin }}</strong>
          <small>当前库存 {{ material.quantity }} {{ material.unit }}，安全库存 {{ material.safety }} {{ material.unit }}</small>
        </div>
        <label>{{ operation }}数量（{{ material.unit }}）
          <input v-model="quantity" class="biz-input" type="number" min="1" step="1" inputmode="numeric"
            required autofocus placeholder="输入正整数" @input="error = ''" />
        </label>
        <label>备注
          <input v-model="note" class="biz-input" maxlength="60" placeholder="选填，如到货验收或生产领料" />
        </label>
        <span v-if="error" class="deficit" role="alert">{{ error }}</span>
        <div class="operations">
          <button type="button" class="biz-button" @click="dialog?.close()">取消</button>
          <button class="biz-button is-primary" type="submit">确认{{ operation }}</button>
        </div>
      </form>
    </dialog>
  </ModulePage>
</template>

<style scoped>
.filters, .operations, .indicator { display: flex; align-items: center; gap: 8px; }
.filters { padding: 3px; gap: 2px; border-radius: var(--radius); background: var(--muted); border: 1px solid var(--border); }
.filters button { cursor: pointer; border: 0; border-radius: calc(var(--radius) - 2px); background: transparent; color: var(--muted-foreground); font: inherit; padding: 6px 12px; }
.filters [aria-pressed="true"] { color: var(--foreground); background: var(--card); box-shadow: 0 1px 3px #0001; }
.filters button:focus-visible { outline: 2px solid var(--ring); }
.search { width: min(280px, 100%); }
.notice { margin: 0 0 14px; color: var(--as-highlight); }
.stock-row, .record {
  display: grid;
  align-items: center;
  grid-template-columns: minmax(100px, 1.2fr) .8fr minmax(116px, 1fr) minmax(156px, 2fr) 120px;
  gap: 16px;
  padding: 15px 20px;
  font-variant-numeric: tabular-nums;
}
.stock-row + .stock-row, .record + .record { border-top: 1px solid var(--border); }
.headings, .bin, small, .indicator, .numbers, time { color: var(--muted-foreground); font-size: 13px; }
.headings { padding-block: 12px; }
small { display: block; margin-top: 5px; font-size: 12px; }
strong { font-weight: 600; }
.numbers b { font-size: 17px; color: var(--foreground); }
.indicator > div { flex: 1; }
.indicator > span { min-width: 66px; text-align: right; }
.deficit { color: color-mix(in srgb, #e78312 62%, var(--foreground)); }
.operations { justify-content: end; }
.stock-row .biz-button { padding-inline: 10px; }
.headings :last-child { text-align: right; }
.record { grid-template-columns: 1fr 1fr 2fr auto; }
.note { overflow-wrap: anywhere; }
dialog { margin: auto; width: min(420px, 90vw); box-sizing: border-box; color: var(--foreground); background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); padding: 24px; }
dialog::backdrop { background: rgb(8 18 35 / 48%); }
form, label { display: grid; gap: 18px; }
label { gap: 8px; }
label input { min-width: 0; width: 100%; box-sizing: border-box; }
h2 { font-size: 19px; margin: 0; }
@media (max-width: 1020px) {
  .stock-row, .record { grid-template-columns: 1fr auto; gap: 10px; padding: 14px; }
  .stock-row.headings { display: none; }
  .stock-row.headings + .stock-row { border-top: 0; }
  .bin, .change, time { text-align: right; }
  .numbers { grid-area: 2 / 1; }
  .stock-row .operations { grid-area: 2 / 2; }
  .indicator { grid-column: 1 / -1; }
  .record { font-size: 13px; }
}
</style>
