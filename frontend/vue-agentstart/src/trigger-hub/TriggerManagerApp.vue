<script setup lang="ts">
import { Plus, RefreshCw, Search, Zap } from '@lucide/vue';
import { confirmAction } from '../ui/components/modalService';
import Pagination from '../ui/components/Pagination.vue';
import { ShadcnBoolean as AsShadcnBoolean } from '../ui/components/ShadcnBoolean';

import { Input as AsShadcnInput } from '../ui/shadcn/input';
import { Button as AsShadcnButton } from '../ui/shadcn/button';
import { ShadcnSelect as AsShadcnSelect } from '../ui/components/ShadcnSelect';
import { Textarea as AsShadcnTextarea } from '../ui/shadcn/textarea';

import {onMounted, reactive, ref} from 'vue';
import { createReusableTemplate, useElementSize } from '@vueuse/core';
import {
  createAgentStartClient,
  type CreateScheduledTriggerRequest,
  type TriggerInvocationWire,
  type TriggerWire
} from '../client';
import {useAgentStartClient} from '../client/vue';
import {mergeAgentStartHeaders, useAgentStartConfig} from '../config';
import {Button, Card, Drawer, Input, Modal, Switch, Table, Tag, message, type TableColumnType} from '../ui';

const pageElement = ref<HTMLElement>();
const { width: pageWidth } = useElementSize(pageElement);
const [DefineActions, RowActions] = createReusableTemplate<{ record: TriggerWire }>();
const global = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: global.apiBase ?? '/api',
  headers: () => mergeAgentStartHeaders(global.headers)
});
const rows = ref<TriggerWire[]>([]);
const loading = ref(false);
const error = ref('');
const query = ref('');
const page = ref(1);
const pageSize = ref(10);
const total = ref(0);
const category = ref<'ALL' | 'APPLICATION' | 'USER'>('ALL');
const editorOpen = ref(false);
const saving = ref(false);
const historyOpen = ref(false);
const historyLoading = ref(false);
const current = ref<TriggerWire>();
const invocations = ref<TriggerInvocationWire[]>([]);
const configText = ref('{}');
const form = reactive<CreateScheduledTriggerRequest>({
  name: '',
  type: 'WEBHOOK',
  targetType: 'WORKFLOW',
  targetId: '',
  config: {},
  enabled: true
});
const columns: TableColumnType[] = [
  {title: '名称', dataIndex: 'name', key: 'name', width: '16%'},
  {title: '类型', dataIndex: 'type', key: 'type', width: '10%'},
  {title: '目标', dataIndex: 'targetId', key: 'target', width: '14%'},
  {title: '状态', dataIndex: 'enabled', key: 'enabled', width: 72, align: 'center'},
  {title: '触发次数', dataIndex: 'fireCount', key: 'fireCount', width: 82, align: 'center'},
  {title: '上次触发', dataIndex: 'lastFireAt', key: 'lastFireAt', width: '14%'},
  {title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: '14%'},
  {title: '操作', key: 'actions', width: 158}
];
const pageCount = () => Math.max(1, Math.ceil(total.value / pageSize.value));

function flash(text: string) {
  message.success(text, 2.5);
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const result = await client.triggers.page({
      page: page.value,
      pageSize: pageSize.value,
      keyword: query.value,
      category: category.value === 'ALL' ? undefined : category.value,
    });
    rows.value = result.records;
    total.value = result.total;
  } catch (e: any) {
    error.value = e?.message ?? '触发器加载失败';
  } finally {
    loading.value = false;
  }
}

function search() {
  page.value = 1;
  load();
}

function changeCategory(value: 'ALL' | 'APPLICATION' | 'USER') {
  if (category.value === value) return;
  category.value = value;
  page.value = 1;
  load();
}

function changePage(next: number) {
  if (next < 1 || next > pageCount() || next === page.value) return;
  page.value = next;
  load();
}

function changePageSize() {
  page.value = 1;
  load();
}

function openCreate() {
  Object.assign(form, {name: '', type: 'WEBHOOK', targetType: 'WORKFLOW', targetId: '', config: {}, enabled: true});
  configText.value = '{}';
  editorOpen.value = true;
}

async function save() {
  if (!form.name.trim() || !form.targetId.trim()) return void (message.error('请填写名称和目标 ID'));
  let config: Record<string, unknown>;
  try {
    config = JSON.parse(configText.value || '{}');
  } catch {
    return void (message.error('配置必须是合法 JSON'));
  }
  saving.value = true;
  error.value = '';
  try {
    await client.triggers.create({...form, name: form.name.trim(), targetId: form.targetId.trim(), config});
    editorOpen.value = false;
    flash('触发器已创建');
    await load();
  } catch (e: any) {
    message.error(e?.message ?? '创建失败');
  } finally {
    saving.value = false;
  }
}

async function toggle(row: TriggerWire) {
  try {
    await client.triggers.setEnabled(row.id, !row.enabled);
    row.enabled = !row.enabled;
    flash(row.enabled ? '已启用' : '已停用');
  } catch (e: any) {
    message.error(e?.message ?? '状态更新失败');
  }
}

async function remove(row: TriggerWire) {
  if (!await confirmAction(`确定删除触发器“${row.name}”吗？`)) return;
  try {
    await client.triggers.remove(row.id);
    if (rows.value.length === 1 && page.value > 1) page.value--;
    flash('已删除');
    await load();
  } catch (e: any) {
    message.error(e?.message ?? '删除失败');
  }
}

async function fire(row: TriggerWire) {
  try {
    await client.triggers.fire(row.id, {});
    flash('触发请求已提交');
  } catch (e: any) {
    message.error(e?.message ?? '触发失败');
  }
}

async function openHistory(row: TriggerWire) {
  current.value = row;
  historyOpen.value = true;
  await loadHistory();
}

async function loadHistory() {
  if (!current.value) return;
  historyLoading.value = true;
  try {
    invocations.value = await client.triggers.invocations(current.value.id);
  } catch (e: any) {
    message.error(e?.message ?? '历史加载失败');
  } finally {
    historyLoading.value = false;
  }
}

async function replay(item: TriggerInvocationWire) {
  try {
    await client.triggers.replay(item.id);
    flash('已提交重放');
    await loadHistory();
  } catch (e: any) {
    message.error(e?.message ?? '重放失败');
  }
}

function time(value?: string | null) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—';
}

const triggerTypeLabels: Record<string, string> = {
  WEBHOOK: 'Webhook',
  CRON: '定时任务',
  EVENT: '业务事件',
  CHANNEL_MESSAGE: '消息监听',
  MANUAL: '手动触发',
};

function configOf(row: TriggerWire): Record<string, any> {
  try {
    return row.configJson ? JSON.parse(row.configJson) : (row.config ?? {});
  } catch {
    return row.config ?? {};
  }
}

function displayName(row: TriggerWire) {
  const config = configOf(row);
  if (row.type === 'CHANNEL_MESSAGE') {
    return config.connectionName || config.channelName || row.name;
  }
  return row.name;
}

function sourceText(row: TriggerWire) {
  const config = configOf(row);
  if (config.sourceWorkflowKey) return '工作流发布自动生成';
  return '手工创建';
}

onMounted(load);
</script>

<template>
  <DefineActions v-slot="{ record }">
    <div class="th-actions">
      <Button size="small" type="text" @click="openHistory(record)">历史</Button>
      <Button size="small" type="text" @click="fire(record)">触发</Button>
      <Button size="small" type="text" danger @click="remove(record)">删除</Button>
    </div>
  </DefineActions>
  <div ref="pageElement" class="th as-management">
    <!-- 页面头部 -->
    <div class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo" aria-hidden="true"><Zap /></div>
        <div class="as-page-header-text">
          <div class="as-page-title">触发器管理</div>
          <div class="as-page-subtitle">
            消息监听 · 定时任务 · Webhook · 业务事件
          </div>
        </div>
      </div>

      <div class="as-page-header-controls">
        <div class="th-query">
          <Input v-model:value="query" allow-clear placeholder="搜索名称、类型或目标" aria-label="搜索触发器" @press-enter="search">
            <template #prefix><Search :size="16" /></template>
          </Input>
          <Button @click="search">查询</Button>
        </div>
        <Button :loading="loading" @click="load"><RefreshCw v-if="!loading" />刷新</Button>
        <Button type="primary" @click="openCreate"><Plus />创建触发器</Button>
      </div>
    </div>
    <div v-if="error" class="th-alert"><b>加载失败</b><span>{{ error }}</span>
      <AsShadcnButton variant="ghost" size="icon-sm" aria-label="关闭错误提示" @click="error=''">×</AsShadcnButton>
    </div>
    <div class="as-management-toolbar">
      <div class="as-filter-tabs" role="group" aria-label="触发器分类">
        <Button v-for="item in ([['ALL','全部触发器'],['APPLICATION','应用触发器'],['USER','用户触发器']] as const)"
          :key="item[0]" type="text" :aria-pressed="category === item[0]" @click="changeCategory(item[0])">{{ item[1] }}</Button>
      </div>
    </div>
    <div v-if="pageWidth > 0 && pageWidth < 980 && rows.length" class="as-management-grid">
      <Card v-for="record in rows" :key="record.id" variant="management" :title="displayName(record)"
        :subtitle="sourceText(record) + ' · ' + record.id">
        <template #icon><Zap /></template>
        <template #badge><Switch :checked="record.enabled" :aria-label="displayName(record) + ' 启用状态'" @change="toggle(record)" /></template>
        <dl class="th-summary">
          <div><dt>目标</dt><dd>{{ record.targetType || 'WORKFLOW' }} · {{ record.targetId }}</dd></div>
          <div><dt>上次触发</dt><dd>{{ time(record.lastFireAt) }}</dd></div>
          <div><dt>创建时间</dt><dd>{{ time(record.createdAt) }}</dd></div>
        </dl>
        <template #meta><Tag color="blue">{{ triggerTypeLabels[record.type] || record.type }}</Tag>{{ record.fireCount ?? 0 }} 次</template>
        <template #actions><RowActions :record="record" /></template>
      </Card>
    </div>
    <Table v-else :columns="columns" :data-source="rows" :loading="loading" row-key="id">
      <template #emptyText>暂无触发器</template>
      <template #bodyCell="{column, record}">
        <div v-if="column.key === 'name'" class="th-cell-stack"><b>{{ displayName(record) }}</b><small :title="record.id">{{ sourceText(record) }} · {{ record.id }}</small></div>
        <Tag v-else-if="column.key === 'type'" color="blue">{{ triggerTypeLabels[record.type] || record.type }}</Tag>
        <div v-else-if="column.key === 'target'" class="th-cell-stack"><small>{{ record.targetType || 'WORKFLOW' }}</small><span :title="record.targetId">{{ record.targetId }}</span></div>
        <Switch v-else-if="column.key === 'enabled'" :checked="record.enabled" :aria-label="record.enabled ? '停用' : '启用'" @change="toggle(record)" />
        <template v-else-if="column.key === 'fireCount'">{{ record.fireCount ?? 0 }}</template>
        <template v-else-if="column.key === 'lastFireAt'">{{ time(record.lastFireAt) }}</template>
        <template v-else-if="column.key === 'createdAt'">{{ time(record.createdAt) }}</template>
        <RowActions v-else-if="column.key === 'actions'" :record="record" />
      </template>
    </Table>
    <Pagination v-if="total" :total="total" :page="page" :page-size="pageSize" @page-change="changePage" @page-size-change="size => { pageSize = size; changePageSize(); }" />

    <Modal v-model:open="editorOpen" class="th-modal" centered :width="620" :mask-closable="!saving"
           :keyboard="!saving" :closable="!saving">
      <template #title>
        <div class="as-modal-heading">
          <div class="as-modal-title">创建触发器</div>
          <div class="as-modal-subtitle">保存后即可接收事件或按计划调度。</div>
        </div>
      </template>
      <form id="trigger-editor-form" @submit.prevent="save">
        <label><span><i>*</i>名称</span><AsShadcnInput v-model="form.name" required placeholder="订单创建后处理"/></label>
        <div class="th-form-row"><label>触发类型<AsShadcnSelect v-model="form.type">
          <option>WEBHOOK</option>
          <option>CRON</option>
          <option>EVENT</option>
          <option>CHANNEL_MESSAGE</option>
          <option>MANUAL</option>
        </AsShadcnSelect></label><label>目标类型<AsShadcnInput v-model="form.targetType" placeholder="WORKFLOW"/></label></div>
        <label><span><i>*</i>目标 ID</span><AsShadcnInput v-model="form.targetId" required placeholder="工作流或 Agent ID"/></label><label>配置
        JSON<AsShadcnTextarea v-model="configText" rows="8" placeholder='{"path":"order-created"}'></AsShadcnTextarea></label><label
          class="th-check"><AsShadcnBoolean v-model="form.enabled" type="checkbox"/> 创建后立即启用</label>
      </form>
      <template #footer>
          <Button @click="editorOpen=false">取消</Button>
          <Button type="primary" :loading="saving" html-type="submit" form="trigger-editor-form">创建</Button>
      </template>
    </Modal>
    <Drawer v-model:open="historyOpen" width="min(760px, 92vw)">
      <template #title>
        <div class="as-modal-heading">
          <div class="as-modal-title">{{ current?.name }} · 执行历史</div>
          <div class="as-modal-subtitle">失败任务可以使用原始参数重新执行。</div>
        </div>
      </template>
      <template #extra><Button size="small" :loading="historyLoading" @click="loadHistory">↻ 刷新</Button></template>
        <div v-if="historyLoading" class="th-empty">加载中…</div>
        <div v-else-if="!invocations.length" class="th-empty">尚无调用记录</div>
        <div v-else class="th-history">
          <article v-for="item in invocations" :key="item.id"><i :class="item.status.toLowerCase()"></i>
            <div><b>{{ item.source || 'manual' }}</b><small>{{ time(item.createdAt) }} · {{ item.id }}</small>
              <p v-if="item.error">{{ item.error }}</p></div>
            <Tag :color="item.status.toLowerCase() === 'failed' ? 'red' : item.status.toLowerCase() === 'completed' ? 'green' : 'blue'">{{ item.status }}</Tag>
            <Button size="small" @click="replay(item)">重放</Button>
          </article>
        </div>
    </Drawer>
  </div>
</template>

<style scoped>
.th-query { display: flex; align-items: center; gap: 8px; width: 330px; max-width: 100%; min-width: 0; }
.th-alert {
  display: flex; align-items: center; gap: 10px; margin-bottom: 14px; padding: 8px 14px;
  border-radius: var(--radius); color: var(--destructive); background: color-mix(in srgb, currentColor 8%, var(--card));
}
.th-alert span { flex: 1; overflow-wrap: anywhere; }
.th-actions { display: flex; align-items: center; gap: 2px; }
.th-actions button { padding: 0 8px; font-size: 13px; height: 30px; }
.th-actions button:not([data-danger]) { color: var(--as-highlight); }
.th-cell-stack { display: flex; min-width: 0; flex-direction: column; gap: 4px; }
.th-cell-stack > * { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.th-cell-stack small, .th-cell-stack span { color: var(--muted-foreground); font-size: 12px; }
.th :deep(.as-data-table :is(th, td)) { padding-inline: 9px; white-space: normal; }
.th :deep(.as-data-table tr > :first-child) { padding-left: 14px; }
.th-summary { margin: 0; display: grid; gap: 6px; font-size: 12px; }
.th-summary div { display: flex; gap: 8px; }
.th-summary dt { flex: none; color: var(--muted-foreground); }
.th-summary dd { margin-left: auto; text-align: right; overflow-wrap: anywhere; }
#trigger-editor-form { display: grid; gap: 16px; }
#trigger-editor-form label { display: grid; gap: 6px; font-size: 13px; font-weight: 500; min-width: 0; }
#trigger-editor-form label i { color: var(--destructive); margin-right: 4px; font-style: normal; }
#trigger-editor-form .th-check { display: flex; align-items: center; gap: 8px; }
.th-form-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 195px), 1fr)); gap: 14px; }
.th-history { display: grid; gap: 10px; }
.th-history article {
  display: flex; flex-wrap: wrap; align-items: center; gap: 10px; padding: 14px;
  border: 1px solid var(--border); border-radius: var(--radius); background: var(--card);
}
.th-history article > i { width: 7px; height: 7px; border-radius: 50%; background: var(--as-highlight); }
.th-history article > i.completed { background: #12b76a; }
.th-history article > i.failed { background: var(--destructive); }
.th-history article > div { display: grid; gap: 4px; overflow-wrap: anywhere; min-width: 0; flex: 1 1 180px; }
.th-history small, .th-empty { color: var(--muted-foreground); }
.th-history p { margin: 0; color: var(--destructive); font-size: 12px; }
</style>
