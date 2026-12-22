<script setup lang="ts">
import { reactive, ref } from 'vue';
import type { AgentStartClient, EvalCase } from '../client';
import { Button, InlineNotice, Modal, UiInput, UiNativeSelect, UiTextarea } from '../ui';
import { listOf, messageOf, objectOf, pretty, validateCase } from './data';
import type { EvaluationContext } from './launch';
import EvidencePicker from './EvidencePicker.vue';

const props = defineProps<{client: AgentStartClient; row?: EvalCase; taken: string[]; context?: EvaluationContext}>();
const emit = defineEmits<{ save: [row: EvalCase]; close: [] }>();
const source = props.row;
const {query, variables, ...inputExtra} = source?.input ?? {};
const retrieval = source?.expected.retrieval;
const {referenceAnswer,answerContains,answerExcludes,outputEquals,status,requiredNodeKeys,forbiddenTools,...appExtra} = source?.expected.app ?? {};
const error = ref('');
const form = reactive({
  caseKey:source?.caseKey ?? 'Q' + Date.now().toString().slice(-7), query:query ?? props.context?.query ?? '',
  tags:source?.tags?.join(', ') ?? '', severity:source?.severity ?? 'major',
  variables:pretty(variables), inputExtra:Object.keys(inputExtra).length ? pretty(inputExtra) : '',
  mode:retrieval?.mode ?? (props.context?.datasetId && !source ? 'ANSWERABLE' : 'NOT_APPLICABLE'),
  ids:retrieval?.evidenceIds?.join(', ') ?? '', node:retrieval?.nodeKey ?? '',
  reference:referenceAnswer ?? '', required:answerContains?.join('\n') ?? '', excluded:answerExcludes?.join('\n') ?? '',
  outputs:pretty(outputEquals),status:status ?? '',nodes:requiredNodeKeys?.join(', ') ?? '',tools:forbiddenTools?.join(', ') ?? '',
  appExtra:Object.keys(appExtra).length ? pretty(appExtra) : '',
});
function save() {
  try {
    const input = { ...objectOf(form.inputExtra,'输入扩展'),query:form.query,variables:objectOf(form.variables,'输入变量') };
    const app = objectOf(form.appExtra,'其他断言');
    if (form.status.trim()) app.status=form.status.trim();
    if (form.reference) app.referenceAnswer=form.reference;
    if (form.required.trim()) app.answerContains=form.required.split('\n').filter(s=>s.trim());
    if (form.excluded.trim()) app.answerExcludes=form.excluded.split('\n').filter(s=>s.trim());
    if (form.outputs.trim()) app.outputEquals=objectOf(form.outputs,'结构化预期');
    if (form.nodes.trim()) app.requiredNodeKeys=listOf(form.nodes);
    if (form.tools.trim()) app.forbiddenTools=listOf(form.tools);
    const expected: EvalCase['expected'] = {};
    if (Object.keys(app).length) expected.app=app;
    if (form.mode !== 'NOT_APPLICABLE' || retrieval) {
      expected.retrieval={mode:form.mode, evidenceIds:form.mode==='ANSWERABLE' ? listOf(form.ids) : []};
      if (form.node && form.mode!=='NOT_APPLICABLE') expected.retrieval.nodeKey=form.node.trim();
    }
    emit('save',validateCase({ ...source,caseKey:form.caseKey.trim(),input,expected,severity:form.severity,tags:listOf(form.tags) },props.taken));
  } catch (e) {error.value=messageOf(e);}
}
</script>

<template>
  <Modal open :title="row ? '编辑用例' : '添加用例'" :width="752" :mask-closable="false" ok-text="加入草稿"
    :body-style="{maxHeight:'68dvh',overflow:'auto'}" @cancel="emit('close')" @ok="save">
    <div class="ev-form ev-stack">
      <InlineNotice v-if="context?.response" type="warning">
        请先脱敏并核实日志。原回复只供参考，不会自动写入预期。
        <details><summary>查看原回复</summary><pre>{{ context.response }}</pre></details>
      </InlineNotice>
      <div class="ev-grid">
        <label>用例编号<UiInput v-model="form.caseKey" /></label>
        <label>严重度<UiNativeSelect v-model="form.severity">
          <option value="critical">关键</option><option value="major">主要</option><option value="minor">次要</option>
        </UiNativeSelect></label>
      </div>
      <label>标签<UiInput v-model="form.tags" placeholder="用逗号分隔，例如借阅、相似条款" /></label>
      <label>输入问题<UiTextarea v-model="form.query" :rows="2" aria-label="输入问题" /></label>
      <label>输入变量 · JSON 对象<UiTextarea v-model="form.variables" :rows="2" placeholder='{"readerType":"undergraduate"}' /></label>
      <details :open="!!Object.keys(inputExtra).length">
        <summary>多轮对话、历史消息与检索过滤条件</summary>
        <small>多轮用例可用于智能体、对话流和离线评分。用 turns 填写 1 至 8 个先行问题，最后一轮填上方「输入问题」。messages 可提供已有的对话历史。</small>
        <pre>{"turns":["我是本科生，能借几本书？","可以续借吗？"]}</pre>
        <UiTextarea v-model="form.inputExtra" :rows="4" aria-label="输入扩展"
          placeholder='{"messages":[{"role":"user","content":"上轮问题"}],"metadataFilter":{"campus":"西区"}}' />
      </details>
      <h3>检索预期</h3>
      <div class="ev-grid">
        <label>是否有依据<UiNativeSelect v-model="form.mode">
          <option value="NOT_APPLICABLE">不考检索</option><option value="ANSWERABLE">有答案</option><option value="UNANSWERABLE">应返回空</option>
        </UiNativeSelect></label>
        <label v-if="form.mode!=='NOT_APPLICABLE'">应用检索节点 ID<UiInput v-model="form.node" placeholder="可选，独立检索留空" /></label>
      </div>
      <EvidencePicker v-if="form.mode==='ANSWERABLE'" v-model="form.ids" :client="client" :context="context" />
      <h3>应用预期</h3>
      <label>参考答案<UiTextarea v-model="form.reference" :rows="2" placeholder="供人工复核或模型裁判参考，按需配置下方断言" /></label>
      <div class="ev-grid">
        <label>必须包含 · 每行一项<UiTextarea v-model="form.required" :rows="2" /></label>
        <label>禁止出现 · 每行一项<UiTextarea v-model="form.excluded" :rows="2" /></label>
      </div>
      <label>结构化输出 · JSON Pointer 与预期值<UiTextarea v-model="form.outputs" :rows="2" placeholder='{"/days":30,"/success":true}' /></label>
      <div class="ev-grid">
        <label>必经节点 ID<UiInput v-model="form.nodes" placeholder="多个 ID 用逗号分隔" /></label>
        <label>禁止调用的工具<UiInput v-model="form.tools" placeholder="多个工具用逗号分隔" /></label>
      </div>
      <details :open="!!status || !!Object.keys(appExtra).length">
        <summary>执行状态、多轮预期与其他断言</summary>
        <label>执行状态<UiInput v-model="form.status" placeholder="例如 SUCCEEDED 或 COMPLETED" /></label>
        <small>priorTurns 按顺序填写每个先行问题的断言，跳过某轮可填空对象。顶层禁止工具和禁止节点对全部轮次生效，其他顶层断言仅检查最后一轮。</small>
        <pre>{"priorTurns":[{"answerContains":["本"]},{}]}</pre>
        <label>其他应用断言 · JSON 对象<UiTextarea v-model="form.appExtra" :rows="4" aria-label="其他应用断言"
          placeholder='{"maxLatencyMs":5000,"toolCounts":{"lookup":1},"branchHandles":{"route":"yes"}}' /></label>
      </details>
    </div>
    <template #footer>
      <span v-if="error" class="ev-error" role="alert">{{ error }}</span>
      <Button @click="emit('close')">取消</Button>
      <Button type="primary" @click="save">加入草稿</Button>
    </template>
  </Modal>
</template>
