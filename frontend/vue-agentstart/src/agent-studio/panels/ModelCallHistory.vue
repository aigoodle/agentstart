<script setup lang="ts">
import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';
import { computed } from 'vue';
import { ApiOutlined, CheckOutlined, CloseOutlined, DownOutlined, ArrowUpOutlined, ArrowDownOutlined } from '@ant-design/icons-vue';
import { Empty } from '../../ui';
import type { StudioModelCall } from '../api';
import ExecutionPayload from './ExecutionPayload.vue';
const props = defineProps<{ calls: StudioModelCall[] }>();
const totals = computed(() => props.calls.reduce((total, call) => ({
  input: total.input + (call.promptTokens ?? 0), output: total.output + (call.completionTokens ?? 0),
  cost: total.cost + (call.costMicros ?? 0), latency: total.latency + (call.latencyMs ?? 0),
  errors: total.errors + (call.success === false ? 1 : 0),
}), { input: 0, output: 0, cost: 0, latency: 0, errors: 0 }));
const inputShare = computed(() => totals.value.input + totals.value.output ? totals.value.input / (totals.value.input + totals.value.output) * 100 : 0);
const orderedCalls = computed(() => [...props.calls].reverse());
const number = (value?: number) => (value ?? 0).toLocaleString('zh-CN');
const duration = (value?: number) => value == null ? '—' : value >= 1000 ? `${(value / 1000).toFixed(2)} s` : `${value} ms`;
const cost = (value?: number) => ((value ?? 0) / 1000000).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 6 });
</script>
<template>
  <section class="model-history">
    <header class="history-head"><div><h3>LLM 调用与计费用量</h3><p>当前会话各轮模型调用，费用按配置的模型定价估算</p></div></header>
    <Empty v-if="!calls.length" description="暂无模型调用记录" />
    <template v-else>
      <div class="usage-overview">
        <div class="usage-item"><span class="usage-label">模型调用</span><div class="usage-value">{{ number(calls.length) }}<small>次</small></div><span class="usage-note" :class="{ 'error-text': totals.errors }">{{ totals.errors ? `${totals.errors} 次失败` : '全部调用成功' }}</span></div>
        <div class="usage-item usage-tokens"><span class="usage-label">Token 用量</span><div class="token-values"><span class="input-color"><ArrowUpOutlined />{{ number(totals.input) }}<small>输入</small></span><span class="output-color"><ArrowDownOutlined />{{ number(totals.output) }}<small>输出</small></span></div><div class="token-bar" role="img" :aria-label="`输入 ${number(totals.input)}，输出 ${number(totals.output)} Token`"><span :style="{ width: `${inputShare}%` }" /><span :style="{ width: `${totals.input + totals.output ? 100 - inputShare : 0}%` }" /></div></div>
        <div class="usage-item"><span class="usage-label">估算总费用</span><div class="usage-value">{{ cost(totals.cost) }}</div><span class="usage-note">以模型配置币种计价</span></div>
        <div class="usage-item"><span class="usage-label">平均响应耗时</span><div class="usage-value usage-latency">{{ duration(totals.latency / calls.length) }}</div><span class="usage-note">包含成功与失败调用</span></div>
      </div>
      <div class="call-list-head"><span>调用明细<small>最近调用在前</small></span><span>展开查看请求与响应</span></div>
      <div class="call-table-head" aria-hidden="true"><span>模型 / 执行节点</span><span>Token 输入 / 输出</span><span>估算费用</span><span>耗时</span><span /></div>
      <CollapsibleSection v-for="call in orderedCalls" :key="call.id" class="model-call" trigger-class="call-summary" icon-position="end">
        <template #trigger>
          <span class="model-identity"><span class="model-icon" :class="call.success === false ? 'failure' : 'success'"><CloseOutlined v-if="call.success === false" /><ApiOutlined v-else /></span><span class="model-heading"><span class="model-name">{{ call.model || '未知模型' }}<CheckOutlined v-if="call.success === true" class="success-text" :aria-label="'调用成功'" /></span><span class="model-node">{{ call.nodeId || 'Agent' }}<span v-if="call.success === false" class="error-text">调用失败</span></span></span></span>
          <span class="call-tokens" :aria-label="`输入 ${call.promptTokens ?? 0} / 输出 ${call.completionTokens ?? 0} Token`"><span class="input-color"><ArrowUpOutlined />{{ number(call.promptTokens) }}</span><span class="output-color"><ArrowDownOutlined />{{ number(call.completionTokens) }}</span></span>
          <span class="call-cost">{{ cost(call.costMicros) }}</span><span class="call-latency">{{ duration(call.latencyMs) }}</span>
        </template>
        <div class="call-body"><div class="call-metadata"><span>调用 ID <code>{{ call.id }}</code></span><span v-if="call.runId">执行 ID <code>{{ call.runId }}</code></span><span>合计 {{ number(call.totalTokens ?? ((call.promptTokens ?? 0) + (call.completionTokens ?? 0))) }} Token</span></div><div v-if="call.errorType" class="call-error" role="alert"><CloseOutlined />{{ call.errorType }}</div><div class="payload-grid"><ExecutionPayload title="请求" :value="call.inputJson" /><ExecutionPayload title="响应" :value="call.outputJson" /></div></div>
      </CollapsibleSection>
    </template>
  </section>
</template>
<style scoped>
.model-history { --usage-input:#147b99; --usage-output:#7955a8; --usage-success:#127c60; --usage-danger:#b54747; color:var(--as-text, var(--foreground)); }.history-head { padding:20px 0 18px; }h3 { margin:0; font-size:15px; font-weight:600; }.history-head p { margin:6px 0 0; font-size:12px; color:var(--as-text-secondary, var(--muted-foreground)); }
.usage-overview { display:grid; grid-template-columns:1fr 1.6fr 1fr 1.1fr; border:1px solid var(--as-border, var(--border)); border-radius:10px; padding:20px 0; background:var(--as-bg-layout, var(--muted)); }.usage-item { display:flex; flex-direction:column; gap:10px; padding:0 20px; min-width:0; }.usage-item + .usage-item { border-left:1px solid var(--as-border, var(--border)); }.usage-label { font-size:12px; color:var(--as-text-secondary, var(--muted-foreground)); }.usage-value { font-size:24px; font-weight:600; letter-spacing:-.5px; line-height:1.2; font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }.usage-value small { margin-left:6px; font-size:11px; font-weight:400; letter-spacing:0; color:var(--as-text-secondary, var(--muted-foreground)); }.usage-latency { font-size:22px; }.usage-note { font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); }
.token-values { display:flex; flex-wrap:wrap; gap:16px; font-variant-numeric:tabular-nums; font-size:21px; font-weight:600; line-height:1.3; }.token-values > span { display:inline-flex; align-items:center; gap:5px; }.token-values .anticon { font-size:12px; }.token-values small { font-size:10px; font-weight:400; color:var(--as-text-secondary, var(--muted-foreground)); }.input-color { color:var(--usage-input); }.output-color { color:var(--usage-output); }.token-bar { display:flex; overflow:hidden; height:4px; background:var(--as-border, var(--border)); border-radius:2px; margin-top:4px; }.token-bar span:first-child { background:var(--usage-input); }.token-bar span:last-child { background:var(--usage-output); }
.call-list-head { display:flex; align-items:center; justify-content:space-between; gap:12px; margin:26px 0 14px; font-size:13px; font-weight:500; }.call-list-head small { font-size:11px; font-weight:400; margin-left:12px; color:var(--as-text-secondary, var(--muted-foreground)); }.call-list-head > span:last-child { font-size:11px; font-weight:400; color:var(--as-text-secondary, var(--muted-foreground)); }.call-table-head { padding-bottom:10px; font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); }.call-table-head > span:nth-child(3),.call-table-head > span:nth-child(4) { text-align:right; }
.model-call { border-top:1px solid var(--as-border, var(--border)); }.model-call:last-child { border-bottom:1px solid var(--as-border, var(--border)); }
.model-identity { display:flex; align-items:center; gap:10px; min-width:0; }.model-icon { display:grid; place-items:center; width:32px; height:32px; border-radius:8px; flex-shrink:0; }.success { color:var(--usage-input); background:color-mix(in srgb,var(--usage-input) 12%,transparent); }.failure { color:var(--usage-danger); background:color-mix(in srgb,var(--usage-danger) 12%,transparent); }.model-heading { min-width:0; display:flex; flex-direction:column; gap:5px; }.model-name { display:flex; gap:7px; align-items:center; font-size:13px; font-weight:500; overflow-wrap:anywhere; }.model-node { display:flex; gap:8px; font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); overflow-wrap:anywhere; }.success-text { color:var(--usage-success); font-size:10px; }.error-text { color:var(--usage-danger); }.call-tokens { display:flex; gap:20px; font-size:12px; font-variant-numeric:tabular-nums; }.call-tokens > span { display:flex; gap:5px; align-items:center; min-width:60px; }.call-tokens .anticon { font-size:10px; }.call-cost,.call-latency { font-size:12px; text-align:right; font-variant-numeric:tabular-nums; }.call-body { padding:0 14px 18px; }.call-metadata { display:flex; flex-wrap:wrap; gap:6px 20px; font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); margin:0 0 14px; overflow-wrap:anywhere; }.call-metadata code { font-family:inherit; }.payload-grid { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1fr); gap:12px; }.call-error { display:flex; gap:8px; padding:10px 12px; border-left:2px solid var(--usage-danger); background:color-mix(in srgb,var(--usage-danger) 7%,transparent); color:var(--usage-danger); font-size:12px; margin-bottom:12px; }
:global(.dark .model-history), :global([data-theme='dark'] .model-history) { --usage-input:#58b8d2; --usage-output:#b69ce5; --usage-success:#46c49e; --usage-danger:#ed9494; }
@media(max-width:800px) { .usage-overview { grid-template-columns:1fr 1fr; row-gap:20px; }.usage-item:nth-child(3) { border-left:0; }.usage-value { font-size:21px; }.token-values { font-size:19px; gap:8px; }.call-table-head { display:none; }.call-tokens { grid-column:1; grid-row:2; padding-left:42px; }.call-cost { grid-column:2; grid-row:2; }.call-latency { grid-column:2; grid-row:1; }.payload-grid { grid-template-columns:1fr; }.call-list-head > span:last-child { display:none; } }


.call-table-head, :deep(.call-summary) { display:grid; grid-template-columns:minmax(160px,1fr) 180px 110px 90px 18px; align-items:center; gap:14px; padding:14px; }
.call-table-head { padding-block:0 10px; font-size:11px; color:var(--as-text-secondary, var(--muted-foreground)); }
.model-call { margin-bottom:10px; border:1px solid var(--as-border, var(--border)); }
.call-body { padding:0; }
@media(max-width:800px) {
  .call-table-head { display:none; }
  :deep(.call-summary) { grid-template-columns:minmax(0,1fr) auto 18px; gap:10px; }
  :deep(.call-summary > .ui-collapsible-chevron) { grid-column:3; grid-row:1 / 3; }
}

.call-table-head, :deep(.call-summary) { display:grid; grid-template-columns:minmax(160px,1fr) 180px 110px 90px 18px; align-items:center; gap:14px; padding:14px; }
.model-call { margin-bottom: 10px; }
@media(max-width:800px) { :deep(.call-summary) { grid-template-columns:minmax(120px,1fr) auto 18px; gap:10px; } :deep(.call-summary > .ui-collapsible-chevron) { grid-column:3; grid-row:1 / 3; } }
</style>
