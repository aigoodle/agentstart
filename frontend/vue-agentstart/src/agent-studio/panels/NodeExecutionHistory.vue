<script setup lang="ts">
import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';
import { computed } from 'vue';
import { CheckOutlined, CloseOutlined, ClockCircleOutlined, BranchesOutlined, LoadingOutlined } from '@ant-design/icons-vue';
import { Empty } from '../../ui';
import type { StudioExecution } from '../api';
import ExecutionPayload from './ExecutionPayload.vue';
const props = defineProps<{ executions: StudioExecution[] }>();
const runs = computed(() => [...props.executions].reverse());
const failedRuns = computed(() => props.executions.filter(run => ['FAILED', 'TIMED_OUT', 'CANCELLED'].includes(run.status)).length);
function steps(run: StudioExecution): any[] { try { const value = JSON.parse(run.stepsJson || '[]'); return Array.isArray(value) ? value : []; } catch { return []; } }
function status(value: string) { return ({ SUCCESS: '执行成功', FAILED: '执行失败', WAITING: '等待输入', RUNNING: '执行中', CANCELLED: '已取消', TIMED_OUT: '执行超时', PAUSED: '已暂停' } as Record<string, string>)[value] || value; }
function tone(value: string) { return value === 'SUCCESS' ? 'success' : ['FAILED', 'TIMED_OUT', 'CANCELLED'].includes(value) ? 'failure' : 'pending'; }
function duration(value?: number) { if (value == null) return '—'; return value >= 1000 ? `${(value / 1000).toFixed(2)} s` : `${value} ms`; }
function elapsed(run: StudioExecution) {
  if (run.elapsedMillis != null) return run.elapsedMillis;
  const records = steps(run);
  const starts = records.map(step => Date.parse(step.startedAt)).filter(Number.isFinite);
  const ends = records.map(step => Date.parse(step.finishedAt)).filter(Number.isFinite);
  return starts.length && ends.length ? Math.max(0, Math.max(...ends) - Math.min(...starts)) : undefined;
}
function nodeLabel(step: any) {
  if (step.title && step.title !== step.nodeId) return step.title;
  return ({ START: '开始', END: '结束', LLM: '大语言模型', ANSWER: '直接回复', AGENT: '智能体', CODE: '代码执行', HTTP_REQUEST: 'HTTP 请求', IF_ELSE: '条件分支', KNOWLEDGE_RETRIEVAL: '知识检索' } as Record<string, string>)[step.nodeType] || step.nodeId;
}
function time(value?: string) { return value ? value.replace('T', ' ').slice(0, 19) : '时间未记录'; }
</script>
<template>
  <section class="run-history">
    <header class="history-head"><div><h3>节点执行过程</h3><p>查看每次执行的节点顺序、运行状态与输入输出</p></div><div class="history-count"><span>{{ executions.length }} 次执行</span><span v-if="failedRuns" class="failure-count">{{ failedRuns }} 次异常</span></div></header>
    <Empty v-if="!runs.length" description="暂无节点执行记录" />
    <div v-else class="run-list">
      <div class="list-caption">最近执行在前<span>时间 / 状态 / 耗时</span></div>
      <CollapsibleSection v-for="(run, index) in runs" :key="run.id" class="run" trigger-class="run-summary" icon-position="end" :default-open="index === 0">
        <template #trigger>
          <span class="run-icon" :class="tone(run.status)"><CheckOutlined v-if="run.status === 'SUCCESS'" /><CloseOutlined v-else-if="tone(run.status) === 'failure'" /><LoadingOutlined v-else-if="run.status === 'RUNNING'" /><ClockCircleOutlined v-else /></span>
          <span class="run-heading"><span class="run-title">执行 {{ executions.length - index }}<span class="run-time">{{ time(run.createdAt) }}</span></span><span class="run-id" :title="run.id">{{ run.id }}</span></span>
          <span class="run-node-count">{{ steps(run).length }} 个节点</span><span class="status-badge" :class="tone(run.status)">{{ status(run.status) }}</span><span class="run-duration"><ClockCircleOutlined />{{ duration(elapsed(run)) }}</span>
        </template>
        <div class="run-body">
          <div v-if="run.error" class="execution-error" role="alert"><CloseOutlined /><span>{{ run.error }}</span></div>
          <CollapsibleSection class="workflow-data"><template #trigger><BranchesOutlined />工作流输入 / 输出</template><div class="payload-grid"><ExecutionPayload title="工作流输入" :value="run.inputsJson" /><ExecutionPayload title="工作流输出" :value="run.outputsJson" /></div></CollapsibleSection>
          <ol class="node-timeline">
            <li v-for="(step, stepIndex) in steps(run)" :key="`${step.nodeId}-${stepIndex}`" class="node-item">
              <span class="node-marker" :class="step.failed ? 'failure' : 'success'"><CloseOutlined v-if="step.failed" /><CheckOutlined v-else /></span>
              <CollapsibleSection class="node-detail" trigger-class="node-summary" icon-position="end" :default-open="step.failed">
                <template #trigger><span class="node-heading"><span class="node-name">{{ nodeLabel(step) }}</span><span class="node-type">{{ step.nodeType }}</span><span v-if="step.attempt > 1" class="retry-badge">第 {{ step.attempt }} 次尝试</span></span><span class="node-state" :class="step.failed ? 'failure-text' : ''">{{ step.failed ? '失败' : '完成' }}</span><span class="node-duration">{{ duration(step.elapsedMillis) }}</span></template>
                <div class="node-body"><div class="node-meta"><span>节点 ID <code>{{ step.nodeId }}</code></span><span v-if="step.tokenCount != null">{{ step.tokenCount }} Token</span></div><div v-if="step.error" class="execution-error" role="alert"><CloseOutlined /><span>{{ step.error }}</span></div><div class="payload-grid"><ExecutionPayload title="节点输入" :value="step.inputs" empty-text="此历史记录未采集节点输入" /><ExecutionPayload title="输出" :value="step.outputs ?? step.outputSummary" /></div></div>
              </CollapsibleSection>
            </li>
          </ol>
        </div>
      </CollapsibleSection>
    </div>
  </section>
</template>
<style scoped>
.run-history { --trace-success:#127c60; --trace-danger:#b54747; --trace-pending:#94691b; color: var(--as-text, var(--foreground)); }
.history-head { display:flex; justify-content:space-between; align-items:center; gap:16px; padding:20px 0 18px; }
h3 { margin:0; font-size:15px; font-weight:600; } .history-head p { margin:6px 0 0; font-size:12px; color:var(--as-text-secondary, var(--muted-foreground)); }
.history-count { display:flex; gap:10px; white-space:nowrap; font-size:12px; color:var(--as-text-secondary, var(--muted-foreground)); } .failure-count { color:var(--trace-danger); }
.list-caption { display:flex; justify-content:space-between; padding:0 4px 10px; color:var(--as-text-secondary, var(--muted-foreground)); font-size:11px; }
.run { border:1px solid var(--as-border, var(--border)); border-radius:10px; margin-bottom:12px; background:var(--as-bg, var(--background)); overflow:hidden; }
.run-icon { display:grid; place-items:center; width:34px; height:34px; flex-shrink:0; border-radius:9px; font-size:15px; }
.success { color:var(--trace-success); background:color-mix(in srgb,var(--trace-success) 12%,transparent); }.failure { color:var(--trace-danger); background:color-mix(in srgb,var(--trace-danger) 12%,transparent); }.pending { color:var(--trace-pending); background:color-mix(in srgb,var(--trace-pending) 12%,transparent); }
.run-heading { display:flex; flex-direction:column; gap:5px; flex:1; min-width:0; }.run-title { display:flex; align-items:center; gap:12px; font-size:13px; font-weight:600; }.run-time { font-size:12px; font-weight:400; color:var(--as-text-secondary, var(--muted-foreground)); font-variant-numeric:tabular-nums; }
.run-id { font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.run-node-count { font-size:12px; color:var(--as-text-secondary, var(--muted-foreground)); white-space:nowrap; }.status-badge { padding:4px 8px; font-size:11px; border-radius:5px; white-space:nowrap; font-weight:500; }.run-duration { display:flex; align-items:center; gap:5px; font-size:12px; min-width:80px; justify-content:flex-end; font-variant-numeric:tabular-nums; }

.run-body { padding:0 16px 16px; border-top:1px solid var(--as-border, var(--border)); }.workflow-data { margin:14px 0 20px; }
.payload-grid { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1fr); gap:12px; }
.node-timeline { list-style:none; padding:0; margin:0; }.node-item { position:relative; padding:0 0 12px 30px; }.node-item:not(:last-child)::before { content:''; position:absolute; left:10px; top:25px; bottom:-3px; width:1px; background:var(--as-border, var(--border)); }.node-item:last-child { padding-bottom:0; }
.node-marker { position:absolute; left:0; top:12px; display:grid; place-items:center; width:21px; height:21px; border-radius:50%; font-size:10px; }.node-detail { border:1px solid var(--as-border, var(--border)); border-radius:7px; overflow:hidden; }.node-heading { display:flex; flex:1; min-width:0; gap:8px; align-items:center; flex-wrap:wrap; }.node-name { font-size:13px; font-weight:500; overflow-wrap:anywhere; }.node-type { font-size:10px; padding:2px 5px; color:var(--as-text-secondary, var(--muted-foreground)); border:1px solid var(--as-border, var(--border)); border-radius:4px; }.retry-badge { font-size:10px; color:var(--trace-pending); }.node-state { font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); }.failure-text { color:var(--trace-danger); }.node-duration { width:70px; text-align:right; font-size:12px; font-variant-numeric:tabular-nums; color:var(--as-text-secondary, var(--muted-foreground)); }.node-body { padding:0 12px 12px; }.node-meta { display:flex; gap:14px; margin:0 0 12px; font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); }.node-meta code { font-family:inherit; }
.execution-error { display:flex; gap:9px; margin:12px 0; padding:12px; border-left:2px solid var(--trace-danger); background:color-mix(in srgb,var(--trace-danger) 7%,transparent); color:var(--trace-danger); font-size:12px; line-height:1.7; overflow-wrap:anywhere; }.execution-error > span:last-child { min-width:0; }
:global(.dark .run-history), :global([data-theme='dark'] .run-history) { --trace-success:#46c49e; --trace-danger:#ed9494; --trace-pending:#d4b165; }
@media(max-width:700px) { .history-head { align-items:flex-start; }.history-count { flex-direction:column; gap:4px; }.run-heading { flex-basis:60%; }.run-title { align-items:flex-start; flex-direction:column; gap:4px; }.run-node-count { display:none; }.run-duration { min-width:auto; margin-left:auto; }.run-body { padding:0 10px 12px; }.payload-grid { grid-template-columns:1fr; }.node-item { padding-left:26px; }.node-state { display:none; }.node-duration { width:auto; } }


:deep(.run-summary) { display:flex; align-items:center; gap:12px; padding:16px; }
:deep(.node-summary) { display:flex; align-items:center; gap:12px; min-height:44px; padding:10px 12px; }
.run-body { border-top: 0; padding:0; }
.node-body { padding:0; }
@media(max-width:700px) { :deep(.run-summary) { gap:8px; padding:12px; flex-wrap:wrap; } :deep(.node-summary) { gap:7px; } }
</style>
