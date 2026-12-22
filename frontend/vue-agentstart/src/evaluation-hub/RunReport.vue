<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { ArrowLeft, Download, RefreshCw } from '@lucide/vue';
import type { EvalComparison, EvalItem, EvalRun, EvalReview, EvaluationsNamespace } from '../client';
import { Button, InlineNotice, Modal, UiCheckbox, UiInput, UiNativeSelect, UiTextarea } from '../ui';
import ReportSummary from './ReportSummary.vue';
import { caseTitle, changes, dateOf, decisionNames, download, messageOf, objectOf, percent, pretty, requestId, running, statusNames, targetNames } from './data';

const props=defineProps<{api:EvaluationsNamespace; source:EvalRun; runs:EvalRun[]}>();
const emit=defineEmits<{back:[]; update:[run:EvalRun]; start:[run:EvalRun]}>();
const run=ref(props.source);
const rows=ref<EvalItem[]>([]);
const compared=ref<EvalItem[]>([]);
const baselineId=ref(props.source.plan.baselineId || '');
const comparison=ref<EvalComparison>();
const error=ref('');
const compareError=ref('');
const busy=ref(false);
const comparing=ref(false);
const action=ref<'cancel'|'retry'|'rescore'|'accept'|'review'>();
const actionBusy=ref(false);
const actionError=ref('');
const decision=ref<EvalReview['decision']>('FAIL');
const reason=ref('');
const rules=ref('');
const useJudge=ref(false);
const query=ref('');
const filter=ref('');
const selected=ref('');
const actionId=ref('');
const canReview=computed(()=>['COMPLETED','PARTIAL'].includes(run.value.status));
const active=computed(()=>running(run.value));
const options=computed(()=>props.runs.filter(r=>r.id!==run.value.id && r.status==='COMPLETED' && r.plan.versionId===run.value.plan.versionId && r.plan.targetType===run.value.plan.targetType)
  .map(r=>({value:r.id,label:(r.baseline?'已接受 · ':'')+r.name+' · '+dateOf(r.createdAt)})));
const key=(row:{caseKey:string;repeatNo:number})=>row.repeatNo + '/' + row.caseKey;
const delta=computed(()=>new Map(comparison.value?.pairs.map(p=>[key(p),p.change])));
const visible=computed(()=>rows.value.filter(item=>{
  if (query.value && ![item.caseKey,caseTitle(item.testCase),...(item.testCase.tags ?? [])].join(' ').toLowerCase().includes(query.value.toLowerCase())) return false;
  if (!filter.value) return true;
  if (filter.value==='CRITICAL') return item.score?.critical;
  if (filter.value==='REVIEWED') return item.reviews?.length;
  return item.score?.verdict===filter.value || item.status===filter.value || delta.value.get(key(item))===filter.value;
}));
const current=computed(()=>visible.value.find(r=>r.id===selected.value) || visible.value[0]);
const inspected=computed(()=>{
  const item=current.value;
  if (!item) return [];
  const prior=compared.value.find(r=>key(r)===key(item));
  return [...(prior ? [{label:'基线',row:prior}] : []),{label:'本次',row:item}];
});
const filters=computed(()=>[
  {label:'全部用例',value:''}, {label:'关键失败',value:'CRITICAL'}, {label:'未通过',value:'FAIL'},
  {label:'已通过',value:'PASS'}, {label:'未判定',value:'UNJUDGED'}, {label:'技术错误',value:'ERROR'},
  {label:'已复核',value:'REVIEWED'},
  ...(comparison.value ? [{label:'新增退化',value:'REGRESSED'},{label:'已修复',value:'FIXED'}] : []),
]);
const titles={cancel:'取消实验',retry:'重试技术错误',rescore:'使用现有观测重新评分',accept:'确认作为基线',review:'人工复核'};
let timer:ReturnType<typeof setTimeout> | undefined;
let alive=true;
let generation=0;
onUnmounted(()=>{alive=false;clearTimeout(timer);generation++;});
async function compare() {
  const seq=++generation;
  comparison.value=undefined;
  compared.value=[];
  comparing.value=false;
  compareError.value='';
  filter.value='';
  const id=baselineId.value;
  if (!id || active.value) return;
  comparing.value=true;
  try {
    const report=await props.api.compare(run.value.id,id);
    if (seq!==generation) return;
    const items=await props.api.items(id);
    if (seq!==generation) return;
    compared.value=items;
    comparison.value=report;
  } catch(e) {if (seq===generation) compareError.value=messageOf(e);}
  finally {if (seq===generation) comparing.value=false;}
}
watch(baselineId,compare);
async function load() {
  if (busy.value || !alive) return;
  clearTimeout(timer);
  busy.value=true;
  error.value='';
  try {
    const updated=await props.api.getRun(run.value.id);
    if (!alive) return;
    // Bulk observations can be large. Poll counters only until the target stops.
    if (!running(updated)) rows.value=await props.api.items(updated.id);
    if (!alive) return;
    run.value=updated;
    emit('update',updated);
    if (!running(updated)) await compare();
  } catch(e) {error.value=messageOf(e);}
  finally {
    busy.value=false;
    if (alive && active.value && !error.value) timer=setTimeout(load,1700);
  }
}
function confirm(kind:NonNullable<typeof action.value>) {
  action.value=kind;
  actionId.value=requestId();
  actionError.value='';
  reason.value='';
  useJudge.value=false;
  decision.value=current.value?.score?.critical ? 'FAIL' : 'PASS';
  rules.value=pretty(run.value.plan.rules ?? {});
}
async function apply() {
  if (actionBusy.value) return;
  actionBusy.value=true; actionError.value='';
  const id=run.value.id;
  try {
    if (action.value==='retry') emit('start',await props.api.retryErrors(id,actionId.value));
    else if (action.value==='rescore') emit('start',await props.api.rescore(id,{
      rules:objectOf(rules.value,'规则'),requestId:actionId.value,judge:useJudge.value ? undefined : null,
    }));
    else {
      if (action.value==='cancel') await props.api.cancel(id);
      if (action.value==='accept') await props.api.acceptBaseline(id);
      if (action.value==='review' && current.value) {
        if (!reason.value.trim()) throw new Error('请填写复核理由');
        await props.api.review(current.value.id,{decision:decision.value,reason:reason.value.trim()});
      }
      await load();
    }
    action.value=undefined;
  } catch(e) {actionError.value=messageOf(e);}
  finally {actionBusy.value=false;}
}
function exportReport() {
  download('evaluation-'+run.value.id+'.json',pretty({run:run.value,items:rows.value,comparison:comparison.value,baselineId:baselineId.value,baselineItems:compared.value}));
}
void load();
</script>

<template>
  <div class="ev-stack ev-sheet">
    <div class="ev-bar">
      <Button type="text" :icon="ArrowLeft" @click="emit('back')">实验记录</Button>
      <h2>{{run.name}}</h2>
      <span class="ev-sub">{{targetNames[run.plan.targetType]}} · {{statusNames[run.status]}} {{run.baseline?'· 已接受为基线':''}}</span>
      <div class="ev-end ev-bar">
        <Button :icon="RefreshCw" size="small" :loading="busy" @click="load">刷新</Button>
        <Button v-if="active" size="small" danger :disabled="busy" @click="confirm('cancel')">取消实验</Button>
        <template v-else>
          <Button v-if="rows.some(r=>r.status==='ERROR') && run.status!=='CANCELLED'" size="small" :disabled="busy" @click="confirm('retry')">重试错误</Button>
          <Button v-if="canReview" size="small" :disabled="busy" @click="confirm('rescore')">重新评分</Button>
          <Button v-if="!run.baseline && run.status==='COMPLETED'" size="small" :disabled="busy || run.summary?.judged!==run.plannedCount || !!run.summary?.criticalFailures" @click="confirm('accept')">设为基线</Button>
          <Button :icon="Download" :disabled="busy || !rows.length || comparing" size="small" @click="exportReport">导出报告</Button>
        </template>
      </div>
    </div>
    <InlineNotice v-if="error || run.error" role="alert">{{error || run.error}}</InlineNotice>
    <div v-if="active" role="status" class="ev-stack ev-empty">
      <strong>{{statusNames[run.status]}} · {{run.completedCount}} / {{run.plannedCount}}</strong>
      <progress :value="run.completedCount" :max="run.plannedCount" aria-label="执行进度"/>
      <small>可返回实验记录，任务会在后台继续。</small>
    </div>
    <div v-else class="ev-stack">
      <div class="ev-bar">
        <label class="ev-bar ev-grow">对比基线
          <UiNativeSelect v-model="baselineId" aria-label="对比基线" :disabled="busy" :options="[{label:'仅看本次实验',value:''},...options]"/>
        </label>
        <small v-if="comparing">正在按用例配对…</small>
        <small>{{dateOf(run.createdAt)}} · Top {{run.plan.topK}} · 重复 {{run.plan.repeats}} 次</small>
      </div>
      <InlineNotice v-if="compareError">无法对比，以下为单次结果。{{compareError}}</InlineNotice>
      <ReportSummary v-if="run.summary?.total" :summary="run.summary" :comparison="comparison" :k="run.plan.topK" :repeats="run.plan.repeats"/>
      <details><summary>实验配置与目标指纹</summary><pre>{{run.id}} · {{run.targetHash}}<br>{{pretty(run.plan)}}</pre></details>
      <div class="ev-bar">
        <h3>逐题分析 <small>{{visible.length}} / {{rows.length}}</small></h3>
        <UiInput v-model="query" class="ev-search" placeholder="搜索问题、标签或编号" aria-label="搜索结果"/>
        <UiNativeSelect v-model="filter" aria-label="结果筛选" :options="filters"/>
      </div>
      <div v-if="current" class="ev-analysis">
        <aside class="ev-questions" aria-label="逐题分析">
          <button v-for="item in visible" :key="item.id" type="button" :aria-pressed="current.id===item.id" @click="selected=item.id">
            <span class="ev-bar">
              <small>{{item.caseKey}} {{run.plan.repeats>1?'#'+item.repeatNo:''}}</small>
              <small v-if="item.score?.critical" class="ev-bad">关键</small>
              <small class="ev-end" :class="{'ev-bad':item.score?.verdict==='FAIL'||item.status==='ERROR','ev-good':item.score?.verdict==='PASS'}">
                {{ delta.get(key(item)) ? changes[delta.get(key(item))!] : item.score?.verdict ? decisionNames[item.score.verdict] : statusNames[item.status] }}
              </small>
            </span>
            {{caseTitle(item.testCase)}}
          </button>
        </aside>
        <div class="ev-inspect ev-stack" aria-live="polite">
          <div class="ev-bar"><h3>{{caseTitle(current.testCase)}}</h3>
            <Button v-if="canReview && !run.baseline && current.status==='COMPLETED'" class="ev-end" :disabled="busy" size="small" @click="confirm('review')">人工复核</Button>
          </div>
          <p v-if="current.testCase.expected.app?.referenceAnswer">参考答案　{{current.testCase.expected.app.referenceAnswer}}</p>
          <details><summary>输入变量与预期条件</summary><pre>{{pretty(current.testCase)}}</pre></details>
          <div class="ev-sides">
            <section v-for="{row,label} in inspected" :key="row.id" class="ev-stack">
              <strong>{{label}} · {{row.score?.verdict ? decisionNames[row.score.verdict] : statusNames[row.status]}}
                <small v-if="row.machineScore">机器判分 · {{decisionNames[row.machineScore.verdict]}}</small>
              </strong>
              <InlineNotice v-if="row.error">{{row.error}}</InlineNotice>
              <details v-if="row.testCase.input.turns?.length">
                <summary>先行对话 · {{row.testCase.input.turns.length}} 轮</summary>
                <div v-for="(question,i) in row.testCase.input.turns" :key="i">
                  <strong>第 {{i+1}} 轮 · {{question}}</strong>
                  <pre v-if="row.testCase.expected.app?.priorTurns">预期 {{pretty(row.testCase.expected.app.priorTurns[i])}}</pre>
                  <pre>实际 {{pretty(row.observation?.priorTurns?.[i]) || '未采集'}}</pre>
                </div>
              </details>
              <strong v-if="row.testCase.input.turns?.length">最后一轮</strong>
              <p v-if="row.observation?.answer">{{row.observation.answer}}</p>
              <pre v-if="row.observation?.outputs">{{pretty(row.observation.outputs)}}</pre>
              <p v-if="row.observation?.retrieved">实际命中 · {{row.observation.retrieved.join('、') || '空返回'}}</p>
              <p v-if="row.score?.metrics?.recallAtK!=null">召回率 · {{percent(row.score.metrics.recallAtK)}}</p>
              <p v-if="row.score?.missingEvidenceIds?.length" class="ev-bad">漏召 · {{row.score.missingEvidenceIds.join('、')}}</p>
              <small v-if="row.score?.note">{{row.score.note}}</small>
              <div v-for="(check,i) in row.score?.checks?.filter(c=>!c.passed)" :key="i" class="ev-bad">{{check.path || check.rule}} · {{check.message}}</div>
              <details><summary>判分依据</summary><pre>{{pretty(row.score)}}</pre></details>
              <details><summary>证据、节点与工具记录</summary><pre>{{pretty(row.observation)}}</pre></details>
              <p v-for="(review,index) in row.reviews" :key="index">人工复核 · {{decisionNames[review.decision]}} · {{review.reason}}<small>{{review.author}} · {{dateOf(review.createdAt)}}</small></p>
            </section>
          </div>
        </div>
      </div>
      <div v-else class="ev-empty">{{busy?'正在读取实验结果…':'当前无匹配用例'}}</div>
    </div>
    <Modal :open="!!action" :title="action && titles[action]" :confirm-loading="actionBusy" :mask-closable="false"
      :closable="!actionBusy" :keyboard="!actionBusy" :cancel-button-props="{disabled:actionBusy}"
      @ok="apply" @cancel="action=undefined">
      <div class="ev-form ev-stack">
        <InlineNotice v-if="actionError" role="alert">{{actionError}}</InlineNotice>
        <p v-if="action==='cancel'">确认停止派发剩余用例？已经开始的服务调用可能产生费用。</p>
        <p v-if="action==='retry'">仅重新执行技术错误项，可能产生调用费用。原报告将保留。</p>
        <p v-if="action==='accept'">确认后此实验将作为版本比较的基线，无法再通过人工复核修改成绩。</p>
        <template v-if="action==='rescore'">
          <p>使用原始观测生成新报告，不再调用评测目标。变更评分规则或裁判配置后，报告将无法与原实验直接对比。</p>
          <label v-if="run.plan.judge" class="ev-check">
            <UiCheckbox v-model="useJudge"/>再次调用原模型裁判，可能产生额外费用
          </label>
          <label>评分规则<UiTextarea v-model="rules" :rows="5" /></label>
        </template>
        <template v-if="action==='review'">
          <p>{{current?.caseKey}} · {{current && caseTitle(current.testCase)}}</p>
          <label>复核结论<UiNativeSelect v-model="decision" :options="[{label:'通过',value:'PASS',disabled:!!current?.score?.critical},{label:'失败',value:'FAIL'}]"/></label>
          <small v-if="current?.score?.critical">关键失败不能手动改为通过。</small>
          <label>复核理由<UiTextarea v-model="reason" :rows="4" maxlength="2000" /></label>
        </template>
      </div>
    </Modal>
  </div>
</template>
