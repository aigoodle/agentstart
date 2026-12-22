<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import type { AgentStartClient, EvalCase, EvalContract, EvalObject, EvalPlan, EvalRun, EvalSet, EvalTarget, EvalValidation } from '../client';
import type { RagPolicy } from '../knowledge-hub/types';
import { defaultRagPolicy } from '../knowledge-hub/types';
import { Button, InlineNotice, Modal, UiCheckbox, UiInput, UiNativeSelect, UiTextarea } from '../ui';
import type { EvaluationContext } from './launch';
import { dateOf, isRecord, listOf, messageOf, objectOf, pretty, readFile, requestId, targetNames } from './data';
import { exampleRun, exampleSet } from './example';

const props = defineProps<{client:AgentStartClient; sets:EvalSet[]; runs:EvalRun[]; context?:EvaluationContext; versionId?:string}>();
const emit = defineEmits<{close:[]; start:[run:EvalRun]}>();
const api=props.client.evaluations;
const choices=computed(()=>props.sets.flatMap(set=>set.versions.map(v=>({
  label: set.name+' · v'+v.version+' · '+v.caseCount+' 题', value:v.id, name:set.name,
}))));
const initialVersion=choices.value.find(v=>v.value===props.versionId) ?? choices.value[0];
const firstTarget=props.context?.datasetId ? 'RAG' : props.context?.appId ? 'WORKFLOW' : 'OFFLINE';
const form=reactive({
  versionId:initialVersion?.value ?? '',target:firstTarget as EvalTarget,name:'',
  appId:props.context?.appId ?? '', datasetId:props.context?.datasetId ?? '',
  targetVersionId:'draft',baselineId:'',topK:props.context?.policy?.rerank.topN ?? (firstTarget==='OFFLINE' ? 2 : 5),
  repeats:1, timeout:60, maxCalls:1000, judge:false,modelId:'',rubric:'',rules:'',mocks:'',observations:'',
  policy:pretty(props.context?.policy),mapping:'',retrievalNodeId:'',datasetIds:'',
});
type Option={value:string;label:string};
const appOptions=ref<(Option & {mode:string})[]>([]);
const datasets=ref<Option[]>([]);
const models=ref<Option[]>([]);
const snapshots=ref<Option[]>([]);
const cases=ref<EvalCase[]>([]);
const catalogError=ref('');
const versionError=ref('');
const error=ref('');
const working=ref(false);
const checked=ref<EvalValidation>();
const contract=ref<EvalContract>();
const chargeAccepted=ref(false);
const request=ref('');
const prepared=ref<EvalPlan>();
const combined=ref<EvalObject>();
const appTarget=computed(()=>!['RAG','OFFLINE'].includes(form.target));
const selectedApp=computed(()=>appOptions.value.find(a=>a.value===form.appId));
const baselines=computed(()=>props.runs.filter(r=>r.status==='COMPLETED' && r.plan.versionId===form.versionId && r.plan.targetType===form.target)
  .map(r=>({label:(r.baseline?'已接受 · ':'')+r.name+' · '+dateOf(r.createdAt),value:r.id})));
const sample=computed(()=>cases.value.length===5 && exampleSet().cases.every((c,i)=>c.caseKey===cases.value[i]?.caseKey && c.input.query===cases.value[i]?.input.query));
const applicable=computed(()=>form.target==='RAG' ? cases.value.filter(c=>['ANSWERABLE','UNANSWERABLE'].includes(c.expected.retrieval?.mode ?? '')).length : cases.value.length);
const planned=computed(()=>applicable.value*form.repeats);
const priorTurns=computed(()=>cases.value.reduce((sum,c)=>sum+(c.input.turns?.length ?? 0),0));
const defaults=computed(()=>choices.value.find(v=>v.value===form.versionId)?.name + ' · ' + targetNames[form.target]);
const advanced=computed(()=>form.target==='OFFLINE' ? '证据和节点映射' : '变量、证据和节点映射');

watch(form,()=>{checked.value=undefined; prepared.value=undefined; chargeAccepted.value=false; error.value='';},{flush:'sync'});
watch(()=>form.versionId,async (id,_,cleanup)=>{
  let old=false;
  cleanup(()=>{old=true;});
  versionError.value='';
  cases.value=[];
  form.baselineId='';
  form.observations='';
  combined.value=undefined;
  if (!id) return;
  try {
    const v=await api.version(id);
    if (!old) cases.value=v.cases;
  } catch(e) {if (!old) versionError.value=messageOf(e);}
},{immediate:true});

watch(()=>form.target,async (target,previous,cleanup)=>{
  let old=false;
  cleanup(()=>{old=true;});
  form.baselineId='';
  catalogError.value='';
  contract.value=undefined;
  if (previous && !appTarget.value) form.appId='';
  try {
    if (target==='RAG') {
      const items=await props.client.knowledge.listDatasets();
      if (old) return;
      datasets.value=items.map(d=>({label:d.name,value:d.id}));
    } else if (appTarget.value && !appOptions.value.length) {
      const apps=await props.client.agents.list();
      if (old) return;
      appOptions.value=apps.map(a=>({label:a.name,value:a.id,mode:(a.mode || 'agent').toUpperCase()}));
      const mode=selectedApp.value?.mode;
      if (!previous && mode && ['AGENT','CHATFLOW','WORKFLOW'].includes(mode)) form.target=mode as EvalTarget;
    }
    if (appTarget.value && selectedApp.value?.mode!==form.target) form.appId='';
  } catch(e) {if (!old) catalogError.value=messageOf(e);}
},{immediate:true});
watch(()=>form.datasetId,()=>{form.policy='';});
watch(()=>form.appId,()=>{
  form.targetVersionId='draft';
  form.mocks='';
  form.mapping='';
  form.datasetIds='';
  form.retrievalNodeId='';
});
watch([selectedApp,()=>form.target],async ([app,type],_,cleanup)=>{
  let old=false;
  cleanup(()=>{old=true;});
  snapshots.value=[];
  if (!app || app.mode!==type) return;
  catalogError.value='';
  try {
    const rows=type==='AGENT'
      ? (await props.client.agents.listVersions(app.value)).filter(v=>v.status!=='DISABLED').map(v=>({label:'发布版本 v'+v.versionNumber,value:v.id}))
      : (await props.client.workflows.listByApp(app.value)).filter(v=>v.version!=='draft' && v.id!==app.value)
        .map(v=>({label:String(v.markedName || v.version || v.id),value:v.id}));
    if (!old) snapshots.value=rows;
  } catch(e) {if (!old) catalogError.value=messageOf(e);}
},{immediate:true});
watch(()=>form.judge,async active=>{
  if (!active || models.value.length) return;
  try {
    models.value=(await props.client.agents.listModelsLite('LLM')).filter(m=>m.enabled!==false).map(m=>({label:m.providerName+' / '+m.modelName,value:m.id}));
  } catch(e) {error.value=messageOf(e);}
});
watch([()=>form.appId,()=>form.targetVersionId,()=>form.mocks,()=>form.datasetIds,()=>form.retrievalNodeId],()=>{contract.value=undefined;});

function setSample(which:'baseline'|'candidate') {
  const data=exampleRun(which);
  form.name=which==='baseline'?'图书馆 · 模拟基线':'图书馆 · 模拟候选';
  form.topK=data.topK;
  form.repeats=1;
  form.observations=pretty(data.observations);
}
async function loadRecords(event:Event) {
  error.value=''; combined.value=undefined;
  try {
    const text=await readFile(event);
    if (!text) return;
    const data=objectOf(text,'实际执行记录');
    if (isRecord(data.baseline) && isRecord(data.candidate)) {
      combined.value=data;
      form.observations='';
    } else form.observations=text;
  } catch(e) {error.value=messageOf(e);}
}
function application() {
  if (!form.appId || selectedApp.value?.mode!==form.target) throw new Error('请选择要评测的应用');
  return {
    targetType:form.target,appId:form.appId,targetVersionId:form.targetVersionId,mocks:objectOf(form.mocks,'模拟响应'),
    ...(form.target!=='AGENT' && form.datasetIds.trim() ? {datasetIds:listOf(form.datasetIds)} : {}),
    ...(form.target!=='AGENT' && form.retrievalNodeId.trim() ? {retrievalNodeId:form.retrievalNodeId.trim()} : {}),
  };
}
async function getContract() {
  working.value=true; error.value='';
  try {contract.value=await api.contract(application());}
  catch(e) {error.value=messageOf(e);}
  finally {working.value=false;}
}
function plan():EvalPlan {
  if (!cases.value.length) throw new Error('请先选择包含用例的评测集版本');
  if (![form.topK,form.repeats,form.timeout].every(v=>Number.isInteger(v)&&v>0)) throw new Error('Top K、重复次数、超时应为正整数');
  if (!Number.isInteger(form.maxCalls)||form.maxCalls<0) throw new Error('执行预算应为非负整数');
  const result:EvalPlan={
    versionId:form.versionId,targetType:form.target,name:form.name.trim() || defaults.value,topK:form.topK,repeats:form.repeats,
    rules:objectOf(form.rules,'评分规则'),timeoutSeconds:form.timeout,maxCalls:form.maxCalls,
  };
  if (form.baselineId) result.baselineId=form.baselineId;
  const mapping=objectOf(form.mapping,'字段映射');
  for (const [key,value] of Object.entries(mapping)) {
    if ((key!=='inputMap' && key!=='evidenceMap' && key!=='nodeMap') || !isRecord(value)) throw new Error('映射仅支持 inputMap、evidenceMap 和 nodeMap 对象');
    result[key]=value;
  }
  if (appTarget.value) Object.assign(result,application());
  if (form.target==='RAG') {
    if (!form.datasetId) throw new Error('请选择一个知识库');
    result.datasetId=form.datasetId;
    if (form.policy.trim()) result.policy=objectOf(form.policy,'检索策略') as unknown as RagPolicy;
  }
  if (form.target==='OFFLINE') {
    const records=objectOf(form.observations,'实际执行记录');
    for (const {caseKey} of cases.value) {
      if (!Object.hasOwn(records,caseKey)) throw new Error('缺少执行记录 · '+caseKey);
      const record=records[caseKey];
      const trials=Array.isArray(record) ? record : [record];
      if (trials.length!==form.repeats) throw new Error(caseKey+' 需要 '+form.repeats+' 条独立执行记录，请检查重复次数');
      if (trials.some(t=>!isRecord(t) || typeof t.status!=='string' || !t.status.trim())) throw new Error(caseKey+' 每条执行记录都应包含 status');
    }
    result.observations=records as EvalPlan['observations'];
  }
  if (form.judge) {
    if (!form.modelId || !form.rubric.trim()) throw new Error('请选择裁判模型并填写量表');
    result.judge={modelId:form.modelId,rubric:form.rubric.trim()};
  }
  return result;
}
async function submit() {
  if (working.value) return;
  working.value=true; error.value='';
  try {
    if (!checked.value || !prepared.value) {
      const current=plan();
      const validated=await api.validate(current);
      prepared.value=current;
      request.value=requestId();
      checked.value=validated;
      if (validated.contract) contract.value=validated.contract;
      return;
    }
    if (checked.value.chargeable && !chargeAccepted.value) return;
    emit('start',await api.start({...prepared.value,planHash:checked.value.planHash,requestId:request.value}));
  } catch(e) {error.value=messageOf(e);}
  finally {working.value=false;}
}
</script>

<template>
  <Modal open title="新建评测实验" :width="810" :mask-closable="false" :closable="!working" :keyboard="!working"
    :body-style="{maxHeight:'65dvh',overflow:'auto'}" @cancel="emit('close')">
    <fieldset class="ev-form ev-stack" :disabled="working" :inert="working">
      <div class="ev-grid">
        <label>评测集版本<UiNativeSelect v-model="form.versionId" :options="choices" aria-label="评测集版本"/></label>
        <label>实验名称<UiInput v-model="form.name" :placeholder="defaults" /></label>
        <label>评测对象<UiNativeSelect v-model="form.target" aria-label="评测对象"
          :options="Object.entries(targetNames).map(([value,label])=>({value,label}))"/></label>
        <label>对比基线<UiNativeSelect v-model="form.baselineId" aria-label="对比基线"
          :options="[{value:'',label:'暂不对比'},...baselines]"/></label>
      </div>
      <InlineNotice v-if="catalogError || versionError">{{catalogError || versionError}}</InlineNotice>
      <small v-if="priorTurns">
        本版本含 {{priorTurns}} 个先行问题。多轮用例仅支持智能体、对话流或离线评分。
        {{form.target==='OFFLINE'?'请在每条多轮记录的 priorTurns 数组按顺序提供先行轮次的观测。':'调用预算按实际执行轮次计算。'}}
      </small>
      <template v-if="form.target==='OFFLINE'">
        <h3>实际执行记录</h3>
        <small>按用例编号提供真实输出。离线评分不会调用目标应用。请勿上传密钥或未脱敏日志。</small>
        <small v-if="form.repeats>1">每题需提供包含 {{form.repeats}} 条独立执行记录的数组，按执行顺序排列。</small>
        <div v-if="sample" class="ev-bar">
          <Button size="small" @click="setSample('baseline')">填入模拟基线</Button>
          <Button size="small" @click="setSample('candidate')">填入模拟候选</Button>
        </div>
        <UiInput type="file" aria-label="选择执行记录文件" accept=".json" @change="loadRecords"/>
        <div v-if="combined" class="ev-bar">文件内包含两份记录
          <Button size="small" @click="form.observations=pretty(combined.baseline)">取基线记录</Button>
          <Button size="small" @click="form.observations=pretty(combined.candidate)">取候选记录</Button>
        </div>
        <UiTextarea v-model="form.observations" aria-label="执行记录" :rows="5" placeholder='{"Q1":{"status":"SUCCEEDED","answer":"本科生可借30天。","outputs":{"days":30},"retrieved":["s1"]}}'/>
      </template>
      <template v-else-if="form.target==='RAG'">
        <label>知识库<UiNativeSelect v-model="form.datasetId" :options="datasets" aria-label="知识库"/></label>
        <details>
          <summary>检索策略 · {{form.policy ? '自定义，仅本次生效' : '沿用知识库配置'}}</summary>
          <div class="ev-bar">
            <Button size="small" @click="form.policy=pretty(defaultRagPolicy())">填入默认模板</Button>
            <Button size="small" @click="form.policy=''">使用知识库策略</Button>
          </div>
          <UiTextarea v-model="form.policy" aria-label="检索策略" :rows="8" placeholder="留空使用知识库策略" />
        </details>
      </template>
      <template v-else>
        <div class="ev-grid">
          <label>应用<UiNativeSelect v-model="form.appId" aria-label="应用" :options="appOptions.filter(a=>a.mode===form.target)"/></label>
          <label>执行版本<UiNativeSelect v-model="form.targetVersionId" aria-label="执行版本"
            :options="[{label:'已保存草稿',value:'draft'},...snapshots]"/></label>
        </div>
        <label>外部动作模拟 · {{form.target==='AGENT'?'工具名对应返回值':'节点 ID 对应完整输出'}}
          <UiTextarea v-model="form.mocks" :rows="3" placeholder='{"node-id":{"result":"OK"}}'/>
        </label>
        <details v-if="form.target!=='AGENT'">
          <summary>应用内检索设置</summary>
          <div class="ev-grid">
            <label>默认检索节点 ID<UiInput v-model="form.retrievalNodeId" placeholder="用例未指定时使用"/></label>
            <label>动态知识库许可列表<UiInput v-model="form.datasetIds" placeholder="多个知识库 ID 用逗号分隔"/></label>
          </div>
        </details>
        <div class="ev-bar">
          <Button size="small" :disabled="!form.appId" @click="getContract">查看输入输出契约</Button>
          <small>只运行已保存的配置，未隔离的外部动作无法执行。</small>
        </div>
        <details v-if="contract" open>
          <summary>目标契约 · {{contract.inputs?.length ?? 0}} 个输入，{{contract.outputs?.length ?? 0}} 个输出</summary>
          <pre>{{pretty(contract)}}</pre>
        </details>
      </template>
      <details>
        <summary>{{advanced}}</summary>
        <small>从评测集的源变量映射到目标变量。证据和节点使用别名对应真实 ID。</small>
        <UiTextarea v-model="form.mapping" :rows="3" aria-label="字段映射" placeholder='{"inputMap":{"question":"query"},"nodeMap":{"search":"n1"},"evidenceMap":{"loan-u":"s1"}}'/>
        <pre v-if="cases.length">{{ pretty(cases[0]?.input) }}</pre>
      </details>
      <div class="ev-grid">
        <label>评测 Top K<UiInput type="number" min="1" v-model.number="form.topK"/></label>
        <label>每题重复次数<UiInput type="number" min="1" max="10" aria-label="每题重复次数" v-model.number="form.repeats"/></label>
        <label>单题超时（秒）<UiInput type="number" min="1" v-model.number="form.timeout"/></label>
        <label>目标与裁判调用上限（0 禁止调用）<UiInput type="number" min="0" max="10000" aria-label="调用上限" v-model.number="form.maxCalls"/></label>
      </div>
      <details>
        <summary>评分规则与发布建议</summary>
        <small>按业务设定规则，比例为 0 至 1。留空使用系统规则。</small>
        <UiTextarea v-model="form.rules" aria-label="评分规则" :rows="3" placeholder='{"minPassRate":0.8,"minRecallAtK":0.9,"maxPassRateDrop":0.02,"minCases":10}'/>
      </details>
      <label class="ev-check"><UiCheckbox v-model="form.judge"/>使用模型裁判，另计模型费用</label>
      <template v-if="form.judge">
        <label>裁判模型<UiNativeSelect v-model="form.modelId" :options="models"/></label>
        <label>评分量表<UiTextarea v-model="form.rubric" :rows="4" placeholder="明确关键事实、依据要求和各档评分标准"/></label>
      </template>
    </fieldset>
    <template #footer>
      <div class="ev-form ev-stack ev-grow">
        <InlineNotice v-if="error" role="alert">{{error}}</InlineNotice>
        <div v-if="checked" role="status">
          <strong>预检通过 · {{checked.plannedCount}} 次评分 · 预计目标与裁判调用 {{checked.estimatedCalls ?? '—'}} 次</strong>
          <div v-for="w in checked.warnings" :key="w">{{w}}</div>
          <label v-if="checked.chargeable" class="ev-check"><UiCheckbox v-model="chargeAccepted"/>确认调用真实服务，可能产生费用</label>
        </div>
        <small v-else>适用 {{applicable}}/{{cases.length}} 题，共 {{planned}} 次。预检不会调用模型或执行目标。</small>
        <div class="ev-bar ev-end">
          <Button :disabled="working" @click="emit('close')">取消</Button>
          <Button v-if="checked" :disabled="working" @click="checked=undefined">重新配置</Button>
          <Button type="primary" :loading="working" :disabled="!cases.length || (checked?.chargeable && !chargeAccepted)" @click="submit">
            {{checked?'开始评测':'预检'}}
          </Button>
        </div>
      </div>
    </template>
  </Modal>
</template>
