<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import { ClipboardCheck, FileStack, FlaskConical, Play, Plus, RefreshCw, Search } from '@lucide/vue';
import { createAgentStartClient, type AgentStartClient, type EvalRun, type EvalSet, type EvalSetDraft } from '../client';
import { useAgentStartClient } from '../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../config';
import { Button, InlineNotice, Modal, Pagination, UiButton, UiInput } from '../ui';
import { dateOf, messageOf, percent, recommendationNames, running, statusNames, targetNames } from './data';
import type { EvaluationContext } from './launch';
import { exampleSet } from './example';
import SetEditor from './SetEditor.vue';
import PlanEditor from './PlanEditor.vue';
import RunReport from './RunReport.vue';
import './evaluation.css';

const props=defineProps<{client?:AgentStartClient; context?:EvaluationContext}>();
const config=useAgentStartConfig();
const injected=useAgentStartClient();
const client=props.client ?? injected ?? createAgentStartClient({baseUrl:config.apiBase,headers:()=>mergeAgentStartHeaders(config.headers)});
const api=client.evaluations;
const sets=shallowRef<EvalSet[]>([]);
const runs=shallowRef<EvalRun[]>([]);
const busy=ref(false);
const error=ref('');
const tab=ref<'sets'|'runs'>('sets');
const editing=shallowRef<EvalSet>();
const creating=shallowRef<{example?:EvalSetDraft}>();
const editor=ref<InstanceType<typeof SetEditor>>();
const report=shallowRef<EvalRun>();
const plan=ref<{versionId?:string}>();
const search=ref('');
const page=ref(1);
const pageSize=ref(20);
const available=computed(()=>sets.value.some(s=>s.versions.length));
const filtered=computed(()=>(tab.value==='sets'?sets.value:runs.value).filter(entry=>entry.name.toLowerCase().includes(search.value.trim().toLowerCase())));
const pageRows=computed(()=>filtered.value.slice((page.value-1)*pageSize.value,page.value*pageSize.value));
const listing=computed(()=>!editing.value && !report.value);
let initial=true;
let timer: ReturnType<typeof setTimeout> | undefined;
let alive=true;

function updateRun(value:EvalRun) {
  runs.value=[value,...runs.value.filter(r=>r.id!==value.id)];
}
function updatedSet(value:EvalSet) {
  sets.value=[value,...sets.value.filter(s=>s.id!==value.id)];
  if (creating.value) {
    creating.value=undefined;
    tab.value='sets';
    search.value='';
    page.value=1;
  }
}
function inspect(run:EvalRun) {
  plan.value=undefined;
  editing.value=undefined;
  tab.value='runs';
  updateRun(run);
  report.value=run;
}
async function openSet(id:string) {
  busy.value=true;error.value='';
  try {editing.value=await api.getSet(id);}
  catch(e) {error.value=messageOf(e);}
  finally {busy.value=false;}
}
async function refresh(quiet=false) {
  if (!alive || busy.value) return;
  if (!quiet) busy.value=true;
  error.value='';
  try {
    // Polling a running experiment must not replace a newly created set with a stale list.
    const [data,history]=await Promise.all([quiet ? undefined : api.listSets(),api.listRuns()]);
    if (!alive || !listing.value || creating.value) return;
    if (data) sets.value=data;
    runs.value=history;
    if (initial && props.context && data) {
      if (props.context.query || props.context.importText != null) {
        if (!data.length) creating.value={};
      } else if (available.value) plan.value={};
    }
    initial=false;
  } catch(e) {if (listing.value) error.value=messageOf(e);}
  finally {if (!quiet) busy.value=false;}
}
function home() {
  report.value=undefined;
  editing.value=undefined;
  search.value='';
  void refresh();
}
watch(tab,()=>{search.value='';page.value=1;});
watch(search,()=>{page.value=1;});
watch([runs,listing,tab,creating],()=>{
  clearTimeout(timer);
  if (listing.value && !creating.value && tab.value==='runs' && runs.value.some(running)) timer=setTimeout(()=>refresh(true),3000);
});
const dirty=computed(()=>!!editor.value?.dirty);
function beforeUnload(event:BeforeUnloadEvent) {
  if (dirty.value) {
    event.preventDefault();
    event.returnValue=true;
  }
}
onMounted(()=>window.addEventListener('beforeunload',beforeUnload));
onUnmounted(()=>{
  alive=false;
  clearTimeout(timer);
  window.removeEventListener('beforeunload',beforeUnload);
});
defineExpose({refresh,dirty});
void refresh();
</script>

<template>
  <section class="as-management ev-hub" :class="{'ev-embedded':context}">
    <header v-if="!context || listing" class="as-page-header">
      <div class="as-page-header-main">
        <div v-if="!context" class="as-page-logo"><ClipboardCheck/></div>
        <div class="as-page-header-text">
          <h1 class="as-page-title">{{context?'选择评测集':'评测中心'}}</h1>
          <div class="as-page-subtitle">{{context?.query?'选择现有草稿或新建评测集，复核后再保存。':'冻结测试样本，对比检索证据、应用输出与执行行为'}}</div>
        </div>
      </div>
      <div v-if="listing" class="as-page-header-controls">
        <Button :icon="RefreshCw" :loading="busy" @click="refresh()">刷新</Button>
        <Button :icon="Plus" :disabled="busy || !!error" @click="creating={}">新建评测集</Button>
        <Button :icon="Play" type="primary" :disabled="busy || !!error || !available" @click="plan={}">新建实验</Button>
      </div>
    </header>
    <InlineNotice v-if="error" class="as-management-error" role="alert">{{error}}</InlineNotice>
    <SetEditor v-if="editing" ref="editor" :client="client" :source="editing" :context="context"
      @saved="updatedSet" @plan="plan={versionId:$event}" @back="home"/>
    <RunReport v-else-if="report" :key="report.id" :source="report" :runs="runs" :api="api" @back="home" @update="updateRun" @start="inspect"/>
    <template v-else>
      <div class="as-management-toolbar ev-toolbar">
        <nav class="as-filter-tabs" aria-label="评测工作区">
          <UiButton variant="ghost" type="button" :aria-pressed="tab==='sets'" @click="tab='sets'">
            <FileStack aria-hidden="true"/>评测集<span class="as-filter-count">{{sets.length}}</span>
          </UiButton>
          <UiButton variant="ghost" type="button" :aria-pressed="tab==='runs'" @click="tab='runs'">
            <FlaskConical aria-hidden="true"/>实验与报告<span class="as-filter-count">{{runs.length}}</span>
          </UiButton>
        </nav>
        <label class="ev-search ev-list-search">
          <Search :size="16" aria-hidden="true"/>
          <UiInput v-model="search" type="search" :placeholder="tab==='sets'?'搜索评测集':'搜索实验'" aria-label="搜索评测"/>
        </label>
      </div>
      <div v-if="!available && sets.length && tab==='sets'" class="ev-hint">评测需要冻结版本。打开评测集，确认用例后选择「冻结版本」。</div>
      <div v-if="!filtered.length" class="ev-empty ev-sheet">
        <template v-if="busy"><span role="status">读取评测数据…</span></template>
        <template v-else-if="error">检查评测模块是否启用及账号权限后刷新。</template>
        <template v-else-if="search">未找到匹配项<Button type="link" @click="search=''">清除搜索</Button></template>
        <template v-else-if="tab==='sets'">
          <FileStack :size="32"/>
          <h2>建立第一份评测集</h2>
          <p>录入输入、标准证据与输出预期，或从 JSONL 导入已有用例。</p>
          <div class="ev-bar">
            <Button type="primary" :icon="Plus" @click="creating={}">创建空白评测集</Button>
            <Button v-if="!context" :icon="FlaskConical" @click="creating={example:exampleSet()}">试用图书馆示例</Button>
          </div>
        </template>
        <template v-else>
          <FlaskConical :size="32"/><h2>暂无实验记录</h2>
          <Button v-if="available" @click="plan={}">配置首次实验</Button>
          <Button v-else-if="sets.length" @click="tab='sets'">查看待冻结的评测集</Button>
          <Button v-else type="primary" :icon="Plus" @click="creating={}">创建空白评测集</Button>
        </template>
      </div>
      <div v-else class="ev-sheet">
        <div class="ev-scroll">
          <table v-if="tab==='sets'" class="ev-table" aria-label="评测集列表">
            <thead><tr><th>评测集名称</th><th>草稿用例</th><th>最新冻结版本</th><th>更新时间</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="set in (pageRows as EvalSet[])" :key="set.id">
                <td><button class="ev-link" :disabled="busy" @click="openSet(set.id)">{{set.name}}</button><small>{{set.description}}</small></td>
                <td>{{set.caseCount}} 题</td>
                <td>{{set.versions.length?'v'+set.versions[0]?.version+' · '+set.versions[0]?.caseCount+' 题':'待冻结'}}</td>
                <td>{{dateOf(set.updatedAt)}}</td>
                <td><div class="ev-bar">
                  <Button size="small" type="text" :disabled="busy" @click="openSet(set.id)">查看与编辑</Button>
                  <Button size="small" :disabled="busy || !set.versions.length" @click="plan={versionId:set.versions[0]?.id}">新建实验</Button>
                </div></td>
              </tr>
            </tbody>
          </table>
          <table v-else class="ev-table" aria-label="实验记录">
            <thead><tr><th>实验名称</th><th>任务状态</th><th>断言通过率</th><th>发布建议</th><th>创建时间</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="run in (pageRows as EvalRun[])" :key="run.id">
                <td><button class="ev-link" @click="inspect(run)">{{run.name}}</button>
                  <small>{{targetNames[run.plan.targetType]}} {{run.baseline?'· 已接受基线':''}} {{run.operation==='RESCORE'?'· 重评':run.operation==='RETRY'?'· 重试':''}}</small></td>
                <td>{{statusNames[run.status]}} {{run.completedCount}}/{{run.plannedCount}}</td>
                <td>{{percent(run.summary?.passRate)}}</td>
                <td :class="{'ev-bad':run.summary?.recommendation==='BLOCK'}">{{run.summary?.recommendation?recommendationNames[run.summary.recommendation]:'—'}}</td>
                <td>{{dateOf(run.createdAt)}}</td>
                <td><Button size="small" @click="inspect(run)">{{running(run)?'查看进度':'查看报告'}}</Button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pagination v-if="filtered.length>10" :total="filtered.length" :page="page" :page-size="pageSize" @page-change="page=$event" @page-size-change="pageSize=$event;page=1"/>
        <Button v-if="tab==='sets' && !context" type="link" size="small" :icon="FlaskConical" :disabled="busy" @click="creating={example:exampleSet()}">载入图书馆模拟用例</Button>
      </div>
    </template>
    <Modal v-if="creating" open centered title="新建评测集" :width="720" class="ev-create-modal"
      :mask-closable="false" :closable="!editor?.busy" :keyboard="!editor?.busy" @cancel="editor?.requestClose()">
      <SetEditor ref="editor" :client="client" :context="context" :example="creating.example"
        @saved="updatedSet" @back="creating=undefined"/>
      <template #footer>
        <Button :disabled="editor?.busy" @click="editor?.requestClose()">取消</Button>
        <Button type="primary" :loading="editor?.busy" :disabled="!editor?.canSave" @click="editor?.save()">创建评测集</Button>
      </template>
    </Modal>
    <PlanEditor v-if="plan" :client="client" :sets="sets" :runs="runs" :version-id="plan.versionId" :context="context"
      @start="inspect" @close="plan=undefined"/>
  </section>
</template>
