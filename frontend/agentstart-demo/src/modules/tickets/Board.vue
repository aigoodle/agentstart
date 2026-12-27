<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { CheckCircleFilled, EnvironmentOutlined, PlusOutlined, UserOutlined, WarningOutlined } from '@ant-design/icons-vue'
import { ModulePage } from '@shell'
import { assignTicket, completeTicket, createTicket, team, ticketColumns, type Ticket } from './model'
import { useTickets } from './store'

const tickets = useTickets()
const query = ref('')
const urgentOnly = ref(false)
const columns = computed(() => ticketColumns(tickets.value, query.value, urgentOnly.value))
const count = computed(() => columns.value.reduce((sum, column) => sum + column.items.length, 0))
const modal = ref<HTMLDialogElement>()
const active = ref<Ticket>()
const draft = ref({ title: '', equipment: '', urgent: false })
const owner = ref('')
const result = ref('')
const error = ref('')
const action = computed(() => !active.value ? '新建工单' : active.value.stage === '待处理' ? '分派工单' : '完成工单')

function clearFilters() {
  query.value = ''
  urgentOnly.value = false
}

async function open(ticket?: Ticket) {
  active.value = ticket
  draft.value = { title: '', equipment: '', urgent: false }
  owner.value = result.value = error.value = ''
  await nextTick()
  modal.value?.showModal()
}

async function save() {
  if (!modal.value?.open) return
  let next: Ticket
  const current = active.value
  try {
    if (!current) {
      next = createTicket(tickets.value, draft.value)
      clearFilters()
    } else {
      next = current.stage === '待处理' ? assignTicket(current, owner.value) : completeTicket(current, result.value)
    }
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '请检查工单内容'
    return
  }
  modal.value.close()
  tickets.value = [next, ...tickets.value.filter(t => t.id !== next.id)]
  await nextTick()
  document.getElementById('ticket-' + next.id)?.focus()
}
</script>

<template>
  <ModulePage title="工单看板" description="登记设备故障，分派维修人员并记录处理结果。" demo>
    <template #actions>
      <button class="biz-button is-primary" @click="open()"><PlusOutlined aria-hidden="true" />新建工单</button>
    </template>

    <div class="biz-toolbar">
      <input v-model="query" class="biz-input lookup" type="search" aria-label="搜索工单" placeholder="搜索单号、设备、故障或处理人" />
      <label class="urgent-filter"><input v-model="urgentOnly" type="checkbox" />只看紧急</label>
      <span class="total" role="status">共 {{ count }} 单</span>
    </div>
    <div v-if="!count" class="biz-panel biz-empty">
      <p>没有符合条件的工单</p>
      <button class="biz-button" @click="clearFilters">清空筛选</button>
    </div>

    <div v-else class="board">
      <section v-for="{ stage, items } in columns" :key="stage" :aria-label="stage">
        <h2>{{ stage }} <span>{{ items.length }}</span></h2>
        <p v-if="!items.length" class="empty">暂无{{ stage }}工单</p>
        <article v-for="ticket in items" :id="'ticket-' + ticket.id" :key="ticket.id" tabindex="-1"
          :aria-label="`工单 ${ticket.id}，${ticket.title}，${stage}`">
          <header>
            <span>WO-{{ ticket.id }}</span>
            <span v-if="ticket.urgent" class="urgent"><WarningOutlined aria-hidden="true" />紧急</span>
          </header>
          <h3>{{ ticket.title }}</h3>
          <p class="equipment"><EnvironmentOutlined aria-hidden="true" />{{ ticket.equipment }}</p>
          <p v-if="ticket.result" class="result">{{ ticket.result }}</p>
          <footer>
            <span><UserOutlined aria-hidden="true" />{{ ticket.owner || '未分派' }}</span>
            <button v-if="stage !== '已完成'" class="biz-button" :aria-label="`${stage === '待处理' ? '分派' : '完成'}工单 WO-${ticket.id}`"
              @click="open(ticket)">{{ stage === '待处理' ? '分派工单' : '完成工单' }}</button>
            <span v-else><CheckCircleFilled aria-hidden="true" class="done" />已完成</span>
          </footer>
        </article>
      </section>
    </div>

    <dialog ref="modal" aria-labelledby="ticket-form-title">
      <form @submit.prevent="save" @input="error = ''">
        <h2 id="ticket-form-title">{{ action }}</h2>
        <template v-if="!active">
          <label>故障描述<input v-model="draft.title" class="biz-input" required maxlength="60" autofocus /></label>
          <label>设备或位置<input v-model="draft.equipment" class="biz-input" required maxlength="40" /></label>
          <label class="urgent-filter"><input v-model="draft.urgent" type="checkbox" />紧急工单</label>
        </template>
        <template v-else>
          <div class="detail">WO-{{ active.id }} · {{ active.equipment }}<h3>{{ active.title }}</h3></div>
          <label v-if="active.stage === '待处理'">维修人员
            <select v-model="owner" class="biz-input" required autofocus>
              <option value="" disabled>请选择维修人员</option>
              <option v-for="name in team" :key="name">{{ name }}</option>
            </select>
          </label>
          <label v-else>处理结果<textarea v-model="result" class="biz-input" required maxlength="120" rows="3" autofocus /></label>
        </template>
        <p v-if="error" class="urgent" role="alert">{{ error }}</p>
        <div class="actions">
          <button class="biz-button" type="button" @click="modal?.close()">取消</button>
          <button class="biz-button is-primary" type="submit">{{ !active ? '创建工单' : active.stage === '待处理' ? '开始处理' : '确认完成' }}</button>
        </div>
      </form>
    </dialog>
  </ModulePage>
</template>

<style scoped>
.lookup { flex: 1; min-width: min(100%, 230px); max-width: 360px; }
.total { margin-left: auto; font-size: 13px; color: var(--muted-foreground); }
.urgent-filter, header span, footer span, .equipment, .actions { display: flex; align-items: center; gap: 7px; }
.urgent-filter { cursor: pointer; min-height: 36px; white-space: nowrap; }
.urgent-filter input { width: 16px; height: 16px; accent-color: var(--as-highlight); }
.board { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 18px; }
section { --stage: #d69937; }
section:nth-child(2) { --stage: var(--as-highlight); }
section:nth-child(3) { --stage: #20a37a; }
section h2 { display: flex; gap: 10px; align-items: center; margin: 0; padding: 12px 2px; font-size: 15px; border-bottom: 2px solid var(--stage); }
h2 span { font-size: 13px; font-variant-numeric: tabular-nums; font-weight: 500; color: var(--muted-foreground); }
article { background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); padding: 16px; margin-top: 14px; overflow-wrap: anywhere; }
article:focus-visible, dialog :focus-visible { outline: 2px solid var(--as-highlight); outline-offset: 2px; }
header, footer { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
header, footer, p, .detail { color: var(--muted-foreground); font-size: 13px; margin: 0; }
h3 { margin: 9px 0 6px; font-size: 16px; color: var(--foreground); font-weight: 600; line-height: 1.5; }
.urgent { color: color-mix(in srgb, #e04848 75%, var(--foreground)); }
.done { color: var(--stage); }
.result { margin-top: 12px; line-height: 1.6; color: var(--foreground); white-space: pre-wrap; }
footer { padding-top: 10px; margin-top: 14px; border-top: 1px solid var(--border); min-height: 40px; }
.empty { padding: 24px 0; text-align: center; }
dialog { width: min(420px, 92vw); box-sizing: border-box; background: var(--card); color: var(--foreground); border: 1px solid var(--border); border-radius: var(--radius); padding: 22px; margin: auto; }
dialog::backdrop { background: rgb(6 16 32 / 45%); }
form, form label:not(.urgent-filter) { display: grid; gap: 8px; min-width: 0; }
form { gap: 18px; overflow-wrap: anywhere; }
form h2 { font-size: 19px; margin: 0; }
form .biz-input { width: 100%; min-width: 0; box-sizing: border-box; }
textarea.biz-input { min-height: 88px; resize: vertical; }
.actions { justify-content: flex-end; }
@media (max-width: 1050px) {
  .board { gap: 12px; }
  article { padding: 12px; }
}
@media (max-width: 800px) {
  .board { grid-template-columns: 1fr; }
  .lookup { max-width: none; flex-basis: 100%; }
  .empty { padding: 12px 0; }
}
</style>
