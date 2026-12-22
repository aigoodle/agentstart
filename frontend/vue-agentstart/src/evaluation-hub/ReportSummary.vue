<script setup lang="ts">
import { computed } from 'vue';
import { CircleAlert, CircleCheck } from '@lucide/vue';
import type { EvalComparison, EvalSummary } from '../client';
import { metricNames, percent, recommendationNames } from './data';

const props=defineProps<{summary:EvalSummary; comparison?:EvalComparison; k:number; repeats:number}>();
const decision=computed(()=>props.comparison || props.summary);
const old=computed(()=>props.comparison?.baseline);
const applicable=computed(()=>Object.keys(metricNames).filter(key=>props.summary.metrics?.[key]!=null ||
  props.summary.coverage?.[key]?.applicable || old.value?.metrics?.[key]!=null));
const visible=computed(()=>['recallAtK','noAnswerRejectionRate'].filter(k=>applicable.value.includes(k)));
function change(x?:number|null) {
  return x==null?'—':(x>0?'+':'') + Number((x*100).toFixed(1)) + ' 个百分点';
}
</script>
<template>
  <section class="ev-stack">
    <div class="ev-decision ev-bar" :class="{'ev-bad':decision.recommendation==='BLOCK','ev-good':decision.recommendation==='PASS'}">
      <component :is="decision.recommendation==='PASS' ? CircleCheck : CircleAlert" :size="18"/>
      <strong>{{recommendationNames[decision.recommendation]}}</strong>
      <span v-if="summary.criticalFailures">{{summary.criticalFailures}} 项关键失败</span>
      <span v-for="reason in decision.reasons" :key="reason">{{reason}}</span>
    </div>
    <div class="ev-totals">
      <div><small>断言通过率</small><strong><span v-if="old">{{percent(old.passRate)}} → </span>{{percent(summary.passRate)}}</strong><small>通过 {{summary.passed}} / 计划 {{summary.total}}</small></div>
      <div v-for="key in visible" :key="key">
        <small>{{metricNames[key]}}{{key==='recallAtK'?'@'+k:''}}</small>
        <strong><span v-if="old">{{percent(old.metrics[key])}} → </span>{{percent(summary.metrics[key])}}</strong>
        <small>实测 {{summary.coverage?.[key]?.measured ?? '—'}} / 适用 {{summary.coverage?.[key]?.applicable ?? '—'}}</small>
      </div>
      <div><small>执行成功 / 已判定 / 计划</small><strong>{{summary.succeeded}} / {{summary.judged}} / {{summary.total}}</strong>
        <small>{{summary.failed}} 失败 · {{summary.unjudged}} 未判定</small></div>
    </div>
    <div v-if="comparison" class="ev-bar">
      <span class="ev-bad">退化 {{comparison.regressed}}</span>
      <span class="ev-good">修复 {{comparison.fixed}}</span>
      持续失败 {{comparison.stillFailed}} · 持续通过 {{comparison.stillPassed}} · 未判定 {{comparison.unjudged}}
      <small v-if="comparison.passRateDelta95">通过率差值 95% 区间 {{change(comparison.passRateDelta95.low)}} 至 {{change(comparison.passRateDelta95.high)}}（{{comparison.passRateDelta95.cases}} 题）</small>
    </div>
    <p v-if="summary.calibration?.reviewed">
      已人工复核 {{summary.calibration.reviewed}} 项 · 与人工结论一致 / 可比项
      · 自动判分 {{summary.calibration.machineAgreed}} / {{summary.calibration.machineCount}}
      · 模型裁判 {{summary.calibration.judgeAgreed}} / {{summary.calibration.judgeCount}}
    </p>
    <details>
      <summary>全部指标、覆盖与用量</summary>
      <div class="ev-scroll">
        <table class="ev-table">
          <thead><tr><th>指标</th><th v-if="old">基线</th><th>本次</th><th v-if="old">变化</th><th>实测 / 适用</th></tr></thead>
          <tbody>
            <tr v-for="key in applicable" :key="key">
              <td>{{metricNames[key]}}{{key.endsWith('AtK') || key==='mrr' ? '@'+k:''}}</td>
              <td v-if="old">{{percent(old.metrics[key])}}</td><td>{{percent(summary.metrics[key])}}</td>
              <td v-if="old">{{change(comparison?.deltas?.[key])}}</td>
              <td>{{summary.coverage?.[key]?.measured ?? '—'}} / {{summary.coverage?.[key]?.applicable ?? '—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="repeats>1">重复 {{repeats}} 次 · 全部通过率 {{percent(summary.allPassRate)}} · 结果翻转率 {{percent(summary.flipRate)}}</p>
      <p>耗时 P50 {{summary.p50Ms ?? '—'}} ms · P95 {{summary.p95Ms ?? '—'}} ms · Token {{summary.tokens ?? '—'}} · 裁判 Token {{summary.judgeTokens ?? '—'}} · 费用 {{summary.cost ?? '—'}}</p>
      <small>— 表示无适用数据或未采集。检索正例指标不计入无答案题。</small>
    </details>
  </section>
</template>
