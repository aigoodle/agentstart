<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import type { AppStudioApi, ObservationDeliveryStatus, ObservationRun } from '../api';
import ExecutionPayload from './ExecutionPayload.vue';
const props = defineProps<{ appId: string; api: AppStudioApi }>();
const roots = ref<ObservationRun[]>([]); const runs = ref<ObservationRun[]>([]);
const selectedTrace = ref(''); const selectedRun = ref(''); const total = ref(0); const offset = ref(0);
const delivery = ref<ObservationDeliveryStatus>({});
const deliveryUnavailable = ref(false);
const queryDisabled = computed(() => delivery.value.querySource === 'none');
const targetTypes = { local: '本地 OTLP 存储', agentstart: '自建 OTLP 采集器', otlp: 'OTLP', langsmith: 'LangSmith' };
const queryLabel = computed(() => {
  const source = delivery.value.querySource;
  return source && source !== 'none' ? targetTypes[source] : '';
});
const hasSnapshots = computed(() => delivery.value.exporters?.some(t => t.type === 'local' || t.type === 'agentstart'));
const statusFilter = ref(''); const loading = ref(false); const error = ref('');
let generation = 0; let detailGeneration = 0;
const active = computed(() => runs.value.find(run => run.id === selectedRun.value));
function otelId(key: 'otel.trace_id' | 'otel.span_id') {
  const id = active.value?.extra?.metadata?.[key];
  const length = key === 'otel.trace_id' ? 32 : 16;
  return typeof id === 'string' && id.length === length && /^[0-9a-f]+$/i.test(id) ? id : '';
}
const traceIdHex = computed(() => otelId('otel.trace_id'));
const spanIdHex = computed(() => otelId('otel.span_id'));
const state = (run: ObservationRun) => String(run.extra?.metadata?.['agentstart.status'] ?? (run.end_time ? (run.error ? 'error' : 'success') : 'running'));
const labels: Record<string,string> = { running: '执行中', success: '成功', error: '失败', failed: '失败', cancelled: '已取消', timed_out: '超时', waiting: '等待输入', paused: '已暂停' };
const duration = (run: ObservationRun) => `${Math.max(0, Date.parse(run.end_time || new Date().toISOString()) - Date.parse(run.start_time))} ms`;
const ordered = computed(() => [...runs.value].sort((a,b) => a.dotted_order.localeCompare(b.dotted_order)));
function depth(run: ObservationRun) { return Math.min(12, run.dotted_order.split('.').length - 1); }
function ttft(run: ObservationRun) { const first = run.events?.find(event => event.name === 'new_token'); return first ? `${Math.max(0, Date.parse(first.time)-Date.parse(run.start_time))} ms` : '—'; }
async function detail(traceId: string) {
  if (!props.api.fetchObservationTrace) return;
  selectedTrace.value = traceId; const seq = ++detailGeneration; const app = props.appId;
  try { const result = await props.api.fetchObservationTrace(app, traceId); if (seq !== detailGeneration || app !== props.appId) return; runs.value = result; if (!result.some(run => run.id === selectedRun.value)) selectedRun.value = result[0]?.id || ''; }
  catch (e: any) { if (seq === detailGeneration) error.value = e?.message || '运行详情加载失败'; }
}
function clearRuns() {
  ++detailGeneration;
  roots.value = []; runs.value = []; selectedTrace.value = ''; selectedRun.value = '';
  offset.value = 0; total.value = 0; error.value = ''; loading.value = false;
}
async function loadDelivery(app: string, seq: number) {
  if (!props.api.fetchObservationDeliveryStatus) return;
  try {
    const value = await props.api.fetchObservationDeliveryStatus(app);
    if (seq !== generation || app !== props.appId) return;
    delivery.value = value;
    deliveryUnavailable.value = false;
    if (queryDisabled.value) clearRuns();
  } catch {
    if (seq !== generation || app !== props.appId) return;
    delivery.value = {};
    deliveryUnavailable.value = true;
  }
}
async function load(reset = false, quiet = false) {
  if (reset) offset.value = 0; const seq = ++generation; const app = props.appId;
  const status = loadDelivery(app, seq);
  // Keep existing queries independent of exporter health. If disabled, check for re-enablement first.
  if (queryDisabled.value) await status;
  if (seq !== generation || queryDisabled.value || !props.api.fetchObservationTraces) return;
  if (!quiet) loading.value = true; error.value = '';
  try { const result = await props.api.fetchObservationTraces(app, { status: statusFilter.value || undefined, limit: 20, offset: offset.value });
    if (seq !== generation || app !== props.appId || queryDisabled.value) return;
    roots.value = result.items; total.value = result.total;
    if (selectedTrace.value) await detail(selectedTrace.value);
  } catch (e: any) { if (seq === generation && !queryDisabled.value) error.value = e?.message || '运行记录加载失败'; }
  finally { if (seq === generation) loading.value = false; }
}
function changePage(delta: number) { offset.value = Math.max(0, offset.value + delta*20); void load(); }
watch(() => props.appId, () => {
  clearRuns();
  delivery.value = {}; deliveryUnavailable.value = false;
  void load(true);
}, { immediate: true });
const timer = setInterval(() => { if (!document.hidden && roots.value.some(run => state(run) === 'running') && !loading.value) void load(false, true); }, 3000);
onBeforeUnmount(() => { ++generation; ++detailGeneration; clearInterval(timer); });
</script>
<template>
  <section class="observation-panel" aria-label="运行追踪">
    <header class="observation-header">
      <div>
        <h3>运行追踪</h3>
        <p v-if="queryDisabled" role="status">本地追踪未启用，暂无可查询的运行记录。仍可查看各目标的投递状态。</p>
        <p v-else-if="queryLabel">运行记录来源 · {{ queryLabel }}</p>
        <p v-else>查看工作流、节点和模型调用的层级、实际输入输出与事件。</p>
      </div>
      <div class="observation-actions">
        <select v-if="!queryDisabled" v-model="statusFilter" aria-label="筛选运行状态" @change="load(true)"><option value="">全部状态</option><option value="running">执行中</option><option value="success">成功</option><option value="error">失败</option><option value="waiting">等待输入</option><option value="cancelled">已取消</option></select>
        <button type="button" :disabled="loading" @click="load()">{{ loading ? '加载中…' : '刷新' }}</button>
      </div>
    </header>
    <p v-if="!queryDisabled && !api.fetchObservationTraces" class="observation-empty">当前宿主尚未接入运行追踪服务。</p>
    <p v-if="deliveryUnavailable" class="observation-empty" role="status">暂时无法读取追踪投递状态，请稍后刷新。</p>
    <p v-if="delivery.pending || delivery.lastError || delivery.failedBatches || delivery.rejectedUpdates || delivery.quarantinedUpdates" class="observation-empty" role="status">待发送 {{ delivery.pending || 0 }} 条 · 失败批次 {{ delivery.failedBatches || 0 }} · 容量拒绝 {{ delivery.rejectedUpdates || 0 }} · 隔离 {{ delivery.quarantinedUpdates || 0 }}<span v-if="delivery.lastError"> · 最近投递失败</span></p>
    <section v-if="delivery.exporters?.length" class="exporters" aria-label="OTLP 追踪投递">
      <strong>OTLP 追踪投递</strong>
      <span v-if="delivery.exporters.length > 1">并行投递至 {{ delivery.exporters.length }} 个目标</span>
      <p>仅显示当前租户可见的目标。待发送为当前队列长度，其余为整个服务进程启动以来的累计值。
        <span v-if="hasSnapshots">本地存储与自建采集器的已发送 Span 数包含运行中快照。</span>
      </p>
      <div v-for="target in delivery.exporters" :key="target.type + ':' + target.name" class="export-row">
        <strong>{{ target.name }} · {{ targetTypes[target.type] || 'OTLP' }}</strong>
        <span :class="{ warning: target.lastError }">{{ target.lastError ? '投递异常' : target.pending ? '等待投递' : target.sentSpans ? '已投递' : '暂无投递' }}</span>
        <span>待发送 {{ target.pending }}</span>
        <span>已发送 {{ target.sentSpans }} 个 Span</span>
        <span :class="{ warning: target.failedBatches }">失败 {{ target.failedBatches }} 批</span>
        <span :class="{ warning: target.droppedSpans }">丢弃 {{ target.droppedSpans }} 个 Span</span>
      </div>
    </section>
    <p v-if="error" role="alert" class="observation-error">{{ error }}</p>
    <div v-if="!queryDisabled && api.fetchObservationTraces" class="observation-layout">
      <div class="observation-list"><p v-if="!roots.length && !loading" class="observation-empty">暂无运行记录。执行一次工作流或 Agent 后刷新查看。</p>
        <button v-for="run in roots" :key="run.id" type="button" class="observation-root" :class="{ selected: selectedTrace === run.trace_id }" @click="detail(run.trace_id)"><strong>{{ run.name }}</strong><span>{{ labels[state(run)] || state(run) }} · {{ duration(run) }}</span><small>{{ new Date(run.start_time).toLocaleString() }}</small></button>
        <footer v-if="total > 20" class="observation-pages"><button :disabled="offset === 0" @click="changePage(-1)">上一页</button><span>{{ offset+1 }}–{{ Math.min(offset+20,total) }} / {{ total }}</span><button :disabled="offset+20 >= total" @click="changePage(1)">下一页</button></footer>
      </div>
      <div class="observation-content"><p v-if="!selectedTrace" class="observation-empty">选择一次运行，查看执行树和调用详情。</p>
        <div v-if="runs.length" class="observation-tree" role="tree" aria-label="执行树"><button v-for="run in ordered" :key="run.id" type="button" role="treeitem" :aria-level="depth(run)+1" :aria-selected="selectedRun === run.id" :style="{ paddingLeft: `${12+depth(run)*16}px` }" @click="selectedRun = run.id"><span class="observation-kind">{{ run.run_type }}</span><strong>{{ run.name }}</strong><span>{{ labels[state(run)] || state(run) }}</span><small>{{ duration(run) }}</small></button></div>
        <section v-if="active" class="observation-detail">
          <div class="observation-meta">
            <span>Run ID：{{ active.id }}</span>
            <span v-if="traceIdHex">OTLP Trace ID：<code>{{ traceIdHex }}</code></span>
            <span v-if="spanIdHex">OTLP Span ID：<code>{{ spanIdHex }}</code></span>
            <span v-if="active.run_type === 'llm'">首 Token：{{ ttft(active) }}</span>
          </div>
          <p v-if="active.error" role="alert" class="observation-error">{{ active.error }}</p>
          <div class="observation-payloads"><ExecutionPayload title="实际输入" :value="active.inputs" /><ExecutionPayload title="实际输出" :value="active.outputs" /></div>
          <details><summary>调用参数与元数据</summary><ExecutionPayload title="参数" :value="active.extra" /></details>
          <details v-if="active.events?.length"><summary>事件（{{ active.events.length }}）</summary><ol class="observation-events"><li v-for="(event,index) in active.events" :key="index"><time>{{ event.time }}</time> {{ event.name }}<ExecutionPayload v-if="event.kwargs && Object.keys(event.kwargs).length" title="事件数据" :value="event.kwargs" /></li></ol></details>
        </section>
      </div>
    </div>
  </section>
</template>
<style scoped>
.exporters { padding: 12px 16px; border-bottom: 1px solid var(--border); color: var(--muted-foreground); font-size: 12px; }
.exporters strong { color: var(--foreground); margin-right: 8px; overflow-wrap: anywhere; }
.exporters p { margin: 4px 0 0; line-height: 1.6; }
.observation-meta code { user-select: all; }
.export-row { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 14px; padding-top: 8px; font-variant-numeric: tabular-nums; }
.export-row strong { margin-right: auto; }
.export-row .warning { color: var(--destructive); }
.observation-panel{margin-top:20px;border:1px solid var(--as-border,var(--border));border-radius:10px;overflow:hidden;color:var(--as-text,var(--foreground))}.observation-header{display:flex;justify-content:space-between;gap:16px;align-items:center;padding:16px;border-bottom:1px solid var(--as-border,var(--border))}h3{margin:0;font-size:14px}.observation-header p{margin:6px 0 0;font-size:12px;color:var(--as-text-secondary,var(--muted-foreground))}.observation-actions{display:flex;gap:8px;flex-shrink:0}button,select{font:inherit;color:inherit;background:var(--as-bg,var(--background));border:1px solid var(--as-border,var(--border));border-radius:6px;padding:6px 10px;font-size:12px;cursor:pointer}button:focus-visible,select:focus-visible{outline:2px solid var(--as-primary,var(--primary));outline-offset:2px}button:disabled{opacity:.5;cursor:default}.observation-layout{display:grid;grid-template-columns:240px minmax(0,1fr)}.observation-list{border-right:1px solid var(--as-border,var(--border));padding:8px}.observation-root{display:flex;flex-direction:column;gap:6px;width:100%;text-align:left;margin-bottom:6px;padding:12px}.observation-root span,.observation-root small{font-size:11px;color:var(--as-text-secondary,var(--muted-foreground))}.selected,[aria-selected=true]{background:var(--as-bg-layout,var(--muted));border-color:var(--as-primary,var(--primary))}.observation-empty{padding:16px;font-size:12px;color:var(--as-text-secondary,var(--muted-foreground))}.observation-content{min-width:0;padding:12px}.observation-tree{display:grid;gap:4px}.observation-tree button{display:flex;align-items:center;gap:8px;text-align:left;min-height:36px}.observation-tree strong{flex:1;overflow-wrap:anywhere;font-weight:500}.observation-kind{font-size:10px;opacity:.7}.observation-detail{margin-top:14px}.observation-meta{display:flex;gap:12px;flex-wrap:wrap;font-size:11px;overflow-wrap:anywhere;margin-bottom:12px;color:var(--as-text-secondary,var(--muted-foreground))}.observation-payloads{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:12px}.observation-error{margin:12px;padding:10px;background:color-mix(in srgb,#b91c1c 8%,transparent);color:#b91c1c;font-size:12px;overflow-wrap:anywhere}details{margin-top:12px;font-size:12px}summary{cursor:pointer;padding:8px 0}.observation-events{padding-left:20px}.observation-events time{font-size:11px;opacity:.7}.observation-pages{display:flex;gap:6px;align-items:center;justify-content:space-between;font-size:11px}@media(max-width:800px){.observation-header{align-items:flex-start;flex-direction:column}.observation-layout{grid-template-columns:1fr}.observation-list{border-right:0;border-bottom:1px solid var(--as-border,var(--border));max-height:240px;overflow:auto}.observation-payloads{grid-template-columns:1fr}}
</style>
