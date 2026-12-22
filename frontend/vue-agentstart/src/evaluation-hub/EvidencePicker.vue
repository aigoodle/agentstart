<script setup lang="ts">
import { ref, watch } from 'vue';
import type { AgentStartClient, DatasetWire, DocumentWire, SegmentWire } from '../client';
import { Button, InlineNotice, UiInput, UiNativeSelect, UiCheckbox } from '../ui';
import { listOf, messageOf } from './data';
import type { EvaluationContext } from './launch';

const props = defineProps<{client: AgentStartClient; context?: EvaluationContext}>();
const ids = defineModel<string>({required:true});
const datasetId = ref(props.context?.datasetId || '');
const docId = ref('');
const datasets = ref<DatasetWire[]>([]);
const documents = ref<DocumentWire[]>([]);
const segments = ref<SegmentWire[]>([]);
const page = ref(1);
const opened = ref(false);
const error = ref('');
const keyword = ref('');
const busy = ref(false);

function toggle(id: string) {
  const selected = new Set(listOf(ids.value));
  if (selected.has(id)) selected.delete(id);
  else selected.add(id);
  ids.value = [...selected].join(', ');
}
async function open() {
  opened.value = !opened.value;
  if (!opened.value || datasets.value.length) return;
  error.value = '';
  try {
    datasets.value = await props.client.knowledge.listDatasets();
    if (!datasetId.value) datasetId.value = datasets.value[0]?.id ?? '';
  } catch (e) { error.value = messageOf(e); }
}
watch([opened, datasetId], async ([visible, id], _, cleanup) => {
  if (!visible || !id) return;
  let obsolete = false;
  cleanup(()=>{obsolete=true;});
  documents.value = [];
  docId.value = '';
  error.value = '';
  try {
    const data = await props.client.knowledge.listDocuments(id);
    if (obsolete) return;
    documents.value = data.filter(d => d.enabled !== false);
    docId.value = documents.value[0]?.id ?? '';
  } catch (e) { if (!obsolete) error.value = messageOf(e); }
});
watch(docId, () => { page.value = 1; keyword.value = ''; });
watch([docId,page], async ([id, current], _, cleanup)=>{
  segments.value = [];
  if (!id) return;
  let obsolete = false;
  cleanup(()=>{obsolete=true;});
  error.value = '';
  busy.value = true;
  try {
    const data = await props.client.knowledge.listSegments(datasetId.value,id,current,20);
    if (!obsolete) segments.value = data;
  } catch(e) { if (!obsolete) error.value = messageOf(e); }
  finally { if (!obsolete) busy.value = false; }
});
</script>

<template>
  <div class="ev-stack">
    <div class="ev-bar">
      <label class="ev-grow">标准证据 ID<UiInput v-model="ids" placeholder="可选取分块或填写 ID，用逗号分隔" /></label>
      <Button size="small" @click="open">{{ opened ? '收起分块' : '查找分块' }}</Button>
    </div>
    <div v-if="context?.evidence?.length" class="ev-snippets">
      <label v-for="hit in context.evidence" :key="hit.segmentId">
        <UiCheckbox :model-value="listOf(ids).includes(hit.segmentId)" @update:model-value="toggle(hit.segmentId)" />
        <span><small>本次召回 · {{ hit.segmentId }}</small>{{ hit.content }}</span>
      </label>
    </div>
    <InlineNotice v-if="error">{{ error }}</InlineNotice>
    <template v-if="opened">
      <div class="ev-grid">
        <label>知识库<UiNativeSelect v-model="datasetId" :options="datasets.map(d=>({value:d.id,label:d.name}))" /></label>
        <label>文档<UiNativeSelect v-model="docId" :options="documents.map(d=>({value:d.id,label:d.name}))" /></label>
      </div>
      <UiInput v-model="keyword" aria-label="筛选当前页分块" placeholder="筛选当前页的分块内容" />
      <div class="ev-snippets">
        <small v-if="busy">正在加载分块…</small>
        <small v-else-if="!segments.length">暂无分块</small>
        <label v-for="row in segments.filter(s=>!keyword || s.content?.includes(keyword))" :key="row.id">
          <UiCheckbox :disabled="row.enabled===false" :model-value="listOf(ids).includes(row.id)" @update:model-value="toggle(row.id)" />
          <span><small>{{ row.id }} {{ row.enabled===false ? '已停用' : '' }}</small>{{ row.content }}</span>
        </label>
      </div>
      <div class="ev-bar">
        <Button size="small" :disabled="page===1 || busy" @click="page--">上一页</Button>第 {{ page }} 页
        <Button size="small" :disabled="segments.length<20 || busy" @click="page++">下一页</Button>
      </div>
    </template>
  </div>
</template>
