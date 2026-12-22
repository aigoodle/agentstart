<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ArrowLeft, BookLock, Download, FileUp, Pencil, Play, Plus, Save, Trash2 } from '@lucide/vue';
import type { AgentStartClient, EvalCase, EvalSet, EvalSetDraft } from '../client';
import { Button, InlineNotice, Modal, Pagination, Popconfirm, UiInput, UiNativeSelect, UiTextarea, message } from '../ui';
import { caseTitle, dateOf, download, importCases, messageOf, readFile } from './data';
import type { EvaluationContext } from './launch';
import CaseEditor from './CaseEditor.vue';

const props = defineProps<{client:AgentStartClient; source?:EvalSet; context?:EvaluationContext; example?:EvalSetDraft}>();
const emit = defineEmits<{back: []; saved: [set:EvalSet]; plan: [versionId:string]}>();
const api = props.client.evaluations;
const set = ref(props.source);
const draft = ref<EvalSetDraft>({
  name: props.source?.name ?? props.example?.name ?? '',
  description: props.source?.description ?? props.example?.description ?? '',
  cases: [...(props.source?.cases ?? props.example?.cases ?? [])],
});
const creating = !props.source;
const nameField = ref<InstanceType<typeof UiInput>>();
const saved = ref(JSON.stringify(draft.value));
const dirty = computed(()=>saved.value!==JSON.stringify(draft.value));
const versionId = ref('');
const frozen = ref<EvalCase[]>([]);
const viewed = computed(()=>versionId.value ? frozen.value : draft.value.cases);
const versions = computed(()=>[...(set.value?.versions ?? [])].sort((a,b)=>b.version-a.version));
const filter = ref('');
const page = ref(1);
const size = ref(20);
const matches = computed(()=>viewed.value.filter(row=>[row.caseKey,caseTitle(row),...(row.tags ?? [])].some(text=>text.toLowerCase().includes(filter.value.trim().toLowerCase()))));
const paged = computed(()=>matches.value.slice((page.value-1)*size.value,page.value*size.value));
const edit = ref<number>();
const fromContext = ref(false);
const busy = ref(false);
const canSave = computed(()=>!busy.value && !!draft.value.name.trim() && (creating || dirty.value));
const error = ref('');
const importing = ref(false);
const buffer = ref('');
const ioError = ref('');
const selected = ref<EvalCase>();
const sourcePending = ref(!!props.context?.query || props.context?.importText != null);
const preview = computed(()=>{
  if (!buffer.value.trim()) return {};
  try {return {cases:importCases(buffer.value,draft.value.cases.map(c=>c.caseKey))};}
  catch (e) { return {error:messageOf(e)}; }
});
function openImport(useContext=false) {
  fromContext.value = useContext;
  buffer.value = useContext ? props.context?.importText ?? '' : '';
  ioError.value = '';
  importing.value = true;
}
function openCase(row?:EvalCase, useContext=false) {
  fromContext.value = useContext;
  edit.value = row ? draft.value.cases.indexOf(row) : -1;
}
function add(rows:EvalCase[]) {
  if (edit.value == null || edit.value < 0) draft.value.cases.push(...rows);
  else draft.value.cases.splice(edit.value,1,...rows);
  if (fromContext.value) sourcePending.value=false;
  filter.value = '';
  page.value = Math.ceil((draft.value.cases.findIndex(c=>c.caseKey===rows[0]?.caseKey)+1)/size.value);
  edit.value=undefined;
  importing.value=false;
}
async function file(event:Event) {
  ioError.value = '';
  try {buffer.value=await readFile(event) ?? buffer.value;}
  catch (e) {ioError.value=messageOf(e);}
}
function remove(row:EvalCase) {
  draft.value.cases=draft.value.cases.filter(item=>item.caseKey!==row.caseKey);
  page.value=Math.max(1,Math.min(page.value,Math.ceil(matches.value.length/size.value)));
}
async function save() {
  if (!canSave.value) return;
  busy.value = true;
  error.value = '';
  try {
    const data = {...draft.value,name:draft.value.name.trim()};
    const updated = set.value ? await api.saveSet(set.value.id,{...data,revision:set.value.revision}) : await api.createSet(data);
    set.value=updated;
    draft.value.name=data.name;
    saved.value=JSON.stringify(data);
    emit('saved',updated);
    message.success(creating ? '已创建评测集' : '已保存草稿');
  } catch (e) {error.value=messageOf(e);}
  finally {busy.value=false;}
}
async function view(id:string) {
  busy.value=true;
  error.value='';
  try {
    frozen.value=id ? (await api.version(id)).cases : [];
    versionId.value=id;
    page.value=1;
    filter.value='';
  } catch (e) {error.value=messageOf(e);}
  finally {busy.value=false;}
}
async function freeze() {
  if (!set.value || dirty.value || busy.value) return;
  busy.value=true;
  error.value='';
  try {
    set.value=await api.freeze(set.value.id,set.value.revision);
    emit('saved',set.value);
    const latest=versions.value[0];
    if (latest) await view(latest.id);
    message.success('已冻结评测集版本');
  } catch(e) {error.value=messageOf(e);}
  finally {busy.value=false;}
}
function exportRows() {
  download(draft.value.name + '.jsonl', viewed.value.map(row=>JSON.stringify(row)).join('\n')+'\n');
}
const discard=ref(false);
function requestClose() {
  if (busy.value) return;
  if (dirty.value) discard.value=true;
  else emit('back');
}
onMounted(()=>{
  if (creating) nameField.value?.focus();
});
defineExpose({dirty,busy,canSave,save,requestClose});
</script>

<template>
  <section class="ev-stack" :class="creating ? 'ev-form ev-create' : 'ev-sheet'" :aria-busy="busy">
    <div v-if="!creating" class="ev-bar">
      <Button :icon="ArrowLeft" type="text" :disabled="busy" @click="requestClose">评测集</Button>
      <h2>{{ draft.name || '编辑评测集' }}</h2>
      <small v-if="dirty">未保存</small>
      <div class="ev-end ev-bar">
        <UiNativeSelect v-if="versions.length" :model-value="versionId" aria-label="评测集版本" :disabled="busy || dirty"
          :options="[{value:'',label:'可编辑草稿'},...versions.map(v=>({value:v.id,label:'v'+v.version+' · '+v.caseCount+' 题'}))]" @update:model-value="view" />
        <template v-if="!versionId">
          <Button :icon="Save" :loading="busy" :disabled="!canSave" @click="save">保存草稿</Button>
          <Popconfirm title="冻结后该版本不可更改，仍可继续编辑草稿。" ok-text="冻结" @confirm="freeze">
            <Button :icon="BookLock" :disabled="!set || dirty || busy || !draft.cases.length">冻结版本</Button>
          </Popconfirm>
        </template>
        <Button v-else type="primary" :icon="Play" :disabled="busy" @click="emit('plan', versionId)">新建实验</Button>
      </div>
    </div>
    <InlineNotice v-if="error" role="alert">{{error}}</InlineNotice>
    <div v-if="!versionId" :class="creating ? 'ev-stack' : 'ev-grid'">
      <label>
        <span>评测集名称 <span v-if="creating" class="ev-error" aria-hidden="true">*</span></span>
        <UiInput ref="nameField" v-model="draft.name" aria-label="评测集名称" required maxlength="160"
          placeholder="例如图书馆借阅与证件办理" :disabled="busy"/>
      </label>
      <label v-if="creating">说明（选填）
        <UiTextarea v-model="draft.description" :rows="3" maxlength="4000" placeholder="记录适用的知识范围与业务条件" :disabled="busy"/>
      </label>
      <label v-else>说明<UiInput v-model="draft.description" maxlength="4000" placeholder="记录适用的知识范围与业务条件" :disabled="busy" /></label>
    </div>
    <template v-for="v in versions" :key="v.id">
      <small v-if="v.id===versionId">只读快照 · 冻结于 {{ dateOf(v.createdAt) }} · {{ v.hash }}</small>
    </template>
    <InlineNotice v-if="!versionId && sourcePending" type="info">
      <div class="ev-bar">
        <span class="ev-grow">{{ context?.importText != null ? '已带入知识库旧版评测集' : context?.query }}</span>
        <Button v-if="context?.importText != null" @click="openImport(true)">检查并导入</Button>
        <Button v-else @click="openCase(undefined,true)">标注并加入</Button>
      </div>
    </InlineNotice>
    <div class="ev-bar" :class="{'ev-create-cases':creating}">
      <h3>用例 <span class="as-filter-count">{{viewed.length}}</span></h3>
      <UiInput v-if="!creating || viewed.length>10 || filter" v-model="filter" placeholder="搜索编号、问题或标签" aria-label="搜索用例" class="ev-search" @update:model-value="page=1" />
      <div class="ev-end ev-bar">
        <Button v-if="!creating" :icon="Download" size="small" :disabled="!viewed.length || busy" @click="exportRows">导出 JSONL</Button>
        <template v-if="!versionId">
          <Button :icon="FileUp" size="small" :disabled="busy" @click="openImport()">导入</Button>
          <Button :icon="Plus" size="small" :type="creating?'default':'primary'" :disabled="busy" @click="openCase()">添加用例</Button>
        </template>
      </div>
    </div>
    <div v-if="!creating || matches.length" class="ev-scroll">
      <table class="ev-table" aria-label="评测用例">
        <thead><tr><th>编号</th><th>输入问题</th><th>检索预期</th><th>应用预期</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="item in paged" :key="item.caseKey">
            <td>{{item.caseKey}} <small v-if="item.severity==='critical'" class="ev-bad">关键</small></td>
            <td><button class="ev-link" @click="selected=item">{{caseTitle(item)}}</button><small v-if="item.tags?.length">{{item.tags.join(' · ')}}</small></td>
            <td>{{item.expected.retrieval?.mode==='ANSWERABLE' ? item.expected.retrieval.evidenceIds?.length+' 条证据' : item.expected.retrieval?.mode==='UNANSWERABLE' ? '空返回' : '不适用'}}</td>
            <td>{{item.expected.app?.referenceAnswer || (item.expected.app ? Object.keys(item.expected.app).length+' 项配置' : '—')}}</td>
            <td>
              <Button v-if="versionId" type="link" size="small" @click="selected=item">查看</Button>
              <div v-else class="ev-bar">
                <Button type="text" size="small" :icon="Pencil" :aria-label="'编辑 '+item.caseKey" :disabled="busy" @click="openCase(item)" />
                <Popconfirm title="从草稿移除此用例？" @confirm="remove(item)">
                  <Button type="text" size="small" :icon="Trash2" :aria-label="'移除 '+item.caseKey" :disabled="busy" />
                </Popconfirm>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <small v-if="creating && !viewed.length">可先创建空白评测集，稍后添加用例或导入 JSONL。</small>
    <div v-else-if="!matches.length" class="ev-empty">{{filter ? '未匹配用例，请调整关键词。' : '添加或导入用例，保存草稿并冻结版本后即可开始实验。'}}</div>
    <Pagination v-else-if="matches.length>10" :page="page" :page-size="size" :total="matches.length" @page-change="page=$event" @page-size-change="size=$event;page=1" />
    <small v-if="!versionId && draft.cases.length">{{creating?'创建后，打开评测集并冻结版本即可开始实验。':'实验只读取冻结版本。冻结后可继续修改草稿，不影响历史结果。'}}</small>
    <CaseEditor v-if="edit!=null" :client="client" :row="draft.cases[edit]"
      :context="fromContext ? context : {datasetId: context?.datasetId}"
      :taken="draft.cases.filter((_,i)=>i!==edit).map(c=>c.caseKey)" @close="edit=undefined" @save="add([$event])" />
    <Modal :open="importing" title="导入用例" :width="720" :mask-closable="false"
      :ok-button-props="{disabled:!preview.cases?.length || !!ioError}" ok-text="追加到草稿" @cancel="importing=false"
      @ok="preview.cases?.length && add(preview.cases)">
      <div class="ev-form ev-stack">
        <small>支持 JSONL、JSON 数组与知识库旧版评测 JSON。不会将旧版预填引用作为模型实际引用。</small>
        <UiInput type="file" accept=".json,.jsonl,.txt" aria-label="选择用例文件" @change="file"/>
        <UiTextarea v-model="buffer" :rows="8" aria-label="粘贴用例" @input="ioError=''"
          placeholder='{"caseKey":"Q1","input":{"query":"借期多久？"},"expected":{"app":{"answerContains":["30天"]}}}' />
        <InlineNotice v-if="ioError || preview.error" role="alert">{{ ioError || preview.error }}</InlineNotice>
        <template v-else-if="preview.cases">
          <h3>可追加 {{preview.cases.length}} 条，预览前 3 条</h3>
          <div v-for="row in preview.cases.slice(0,3)" :key="row.caseKey">{{row.caseKey}} · {{caseTitle(row)}}</div>
        </template>
      </div>
    </Modal>
    <Modal :open="!!selected" title="用例详情" :footer="false" :width="660" @cancel="selected=undefined">
      <div class="ev-form"><pre>{{ JSON.stringify(selected,null,2) }}</pre></div>
    </Modal>
    <Modal :open="discard" title="放弃未保存的草稿？" ok-text="放弃修改" @cancel="discard=false" @ok="emit('back')">
      {{creating?'关闭后将丢失填写的内容和已添加的用例。':'返回列表会清除本次未保存的编辑。'}}
    </Modal>
  </section>
</template>
