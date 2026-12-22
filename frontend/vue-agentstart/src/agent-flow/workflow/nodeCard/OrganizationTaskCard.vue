<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { createAgentStartClient } from '../../../client';
import { useAgentStartClient } from '../../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../../config';
import WfField from '../WfField.vue';
import { assignmentLabels, executionLabels, organizationDefaults, organizationIssue, organizationOutputs } from '../utils/organization_task';

type Member = { id: string; displayName: string; roleIds?: string[] };
type Department = { id: string; name: string };
type Preview = { candidates: { userId: string; name: string; reasons: string[] }[];
  recommendedUserId: string | null; source: string; llmStatus: string };
const model = defineModel<any>({ required: true });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers),
});
const members = ref<Member[]>([]);
const departments = ref<Department[]>([]);
const roles = computed(() => [...new Set(members.value.flatMap(member => member.roleIds ?? []))]);
const directoryError = ref('');
const preview = ref<Preview>();
const previewError = ref('');
const pending = ref(false);
const query = ref('');
const mode = computed(() => model.value.assignment?.mode);
const issue = computed(() => organizationIssue(model.value));
const dynamicId = computed(() => mode.value === 'USER' && String(model.value.assignment.userId ?? '').includes('{{#'));
let searchSequence = 0;
let previewSequence = 0;

function selectMode(event: Event) {
  const next = (event.target as HTMLSelectElement).value;
  model.value.assignment = { mode: next, ...(next === 'SMART' ? { skills: [], useLlm: false } : {}) };
}

async function search() {
  const requestId = ++searchSequence;
  directoryError.value = '';
  try {
    const page = await client.request<{ items: Member[] }>(
      '/organization/members?keyword=' + encodeURIComponent(query.value) + '&page=1&size=100');
    if (requestId === searchSequence) members.value = page.items;
  } catch {
    if (requestId === searchSequence) directoryError.value = '人员目录加载失败，请检查权限后重试。';
  }
}
async function loadDepartments() {
  try {
    departments.value = await client.request<Department[]>('/organization/departments');
  } catch {
    directoryError.value = '部门目录加载失败，可手动填写部门 ID。';
  }
}

onMounted(() => {
  void search();
  void loadDepartments();
});
watch(() => model.value, value => {
  if (!value) return;
  for (const key of ['assignment', 'execution', 'delivery'] as const)
    value[key] ??= { ...organizationDefaults[key] };
}, { immediate: true });
watch(() => model.value.resultSchema, () => {
  model.value.output = organizationOutputs(model.value);
}, { deep: true, immediate: true });
watch(() => [model.value.assignment, model.value.title, model.value.taskType, model.value.inputs?.description], () => {
  previewSequence++;
  preview.value = undefined;
  previewError.value = '';
  pending.value = false;
}, { deep: true });

async function previewAssignment() {
  const id = ++previewSequence;
  pending.value = true;
  previewError.value = '';
  preview.value = undefined;
  const { title, taskType, assignment } = model.value;
  const text = model.value.inputs?.description;
  const description = typeof text === 'string' && !text.includes('{{#') ? text : undefined;
  try {
    const result = await client.request<Preview>('/organization/assignments/preview', {
      method: 'POST', body: JSON.stringify({ title, taskType, description, assignment }),
    });
    if (previewSequence === id) preview.value = result;
  } catch (error) {
    if (previewSequence === id) previewError.value = error instanceof Error ? error.message : '暂时无法预览，请重试';
  } finally {
    if (previewSequence === id) pending.value = false;
  }
}

function jsonField(key: 'inputs' | 'resultSchema') {
  return computed({
    get: () => typeof model.value[key] === 'string' ? model.value[key] : JSON.stringify(model.value[key] ?? {}, null, 2),
    set: (value: string) => {
      try {
        const next = JSON.parse(value);
        model.value[key] = next && typeof next === 'object' && !Array.isArray(next) ? next : value;
      } catch { model.value[key] = value; }
    },
  });
}
const inputs = jsonField('inputs');
const resultSchema = jsonField('resultSchema');
const skills = computed({
  get: () => (model.value.assignment.skills ?? []).join('，'),
  set: (text: string) => { model.value.assignment.skills = text.split(/[,，]/).map(v => v.trim()).filter(Boolean); },
});
</script>

<template>
  <div class="org-task">
    <div class="wf-config-section">
      <WfField title="任务标题" required>
        <input aria-label="任务标题" v-model="model.title" maxlength="200" placeholder="例如，核对项目报价" />
      </WfField>
      <WfField title="任务类型" required>
        <input aria-label="任务类型" v-model.trim="model.taskType" maxlength="96" placeholder="work.summary" />
        <template #hint>个人授权根据任务类型生效。草稿调试只模拟交付，不发出任务。</template>
      </WfField>
      <WfField title="任务输入" foldable>
        <textarea aria-label="任务输入" v-model.lazy="inputs" rows="5" spellcheck="false" />
        <template #hint>用 JSON 对象列出允许分享的字段。从聊天消息发起流程时，<code v-pre>{{#sys.description#}}</code> 是原文，<code v-pre>{{#sys.messageId#}}</code> 是消息 ID。</template>
      </WfField>
    </div>
    <div class="wf-config-section">
      <WfField :key="mode" title="交给谁" required>
        <select aria-label="指派方式" :value="mode" @change="selectMode">
          <option v-for="(label, key) in assignmentLabels" :key="key" :value="key">{{ label }}</option>
        </select>
        <template v-if="mode === 'USER'">
          <div class="search">
            <input aria-label="搜索成员" v-model.trim="query" placeholder="按姓名搜索" @keydown.enter.prevent="search" />
            <button type="button" @click="search">搜索</button>
          </div>
          <select aria-label="选择成员" v-model="model.assignment.userId">
            <option value="">选择成员</option>
            <option v-if="model.assignment.userId && !members.some(person => person.id === model.assignment.userId)"
              :value="model.assignment.userId">{{ model.assignment.userId }}</option>
            <option v-for="person in members" :key="person.id" :value="person.id">{{ person.displayName }} · {{ person.id }}</option>
          </select>
          <input aria-label="成员 ID 或上游变量" v-model.trim="model.assignment.userId" placeholder="或填写上游成员 ID 变量" />
        </template>
        <template v-else>
          <input aria-label="部门 ID" v-model.trim="model.assignment.departmentId" list="org-departments"
            :placeholder="mode === 'DEPARTMENT_LEADER' ? '留空使用发起人主部门' : '部门 ID，留空使用当前租户'" />
          <datalist id="org-departments">
            <option v-for="department in departments" :key="department.id" :value="department.id">{{ department.name }}</option>
          </datalist>
          <template v-if="mode === 'ROLE' || mode === 'SMART'">
            <input aria-label="角色 ID" v-model.trim="model.assignment.roleId" list="org-roles"
              :placeholder="mode === 'ROLE' ? '角色 ID，必填' : '限定角色 ID，可选'" />
            <datalist id="org-roles"><option v-for="role in roles" :key="role" :value="role" /></datalist>
          </template>
          <template v-if="mode === 'SMART'">
            <input aria-label="所需技能" v-model.lazy="skills" placeholder="所需技能，用逗号分隔" />
            <label><input type="checkbox" v-model="model.assignment.useLlm" /> 预览和派单时允许模型辅助排序（可能计费）</label>
          </template>
        </template>
        <div v-if="directoryError" role="alert">{{ directoryError }}</div>
        <div v-if="dynamicId" class="wf-config-hint">运行时按上游成员 ID 核实责任人。</div>
        <button v-else type="button" :disabled="pending || !!issue" @click="previewAssignment">
          {{ pending ? '正在查找…' : '预览候选人' }}
        </button>
        <div v-if="previewError" role="alert">{{ previewError }}</div>
        <div v-if="preview" aria-live="polite" class="preview">
          <span v-if="!preview.candidates.length">当前条件没有符合要求的成员。</span>
          <span v-else-if="!preview.recommendedUserId">暂无充分依据，请人工选择。</span>
          <span v-else>{{ preview.source === 'LLM' ? '模型建议' : '规则推荐' }}</span>
          <div v-for="person in preview.candidates" :key="person.userId">
            <strong>{{ person.name }}{{ person.userId === preview.recommendedUserId ? ' · 推荐' : '' }}</strong>
            <p>{{ person.reasons.join(' · ') }}</p>
          </div>
        </div>
      </WfField>
      <WfField title="执行方式" required>
        <select aria-label="执行方式" v-model="model.execution.mode">
          <option v-for="(label, key) in executionLabels" :key="key" :value="key">{{ label }}</option>
        </select>
        <template #hint>未获个人授权时交给本人。自动完成仅限允许的任务类型。</template>
      </WfField>
      <WfField title="关联群聊">
        <input aria-label="群聊 ID" v-model.trim="model.delivery.conversationId" placeholder="群聊 ID 或上游变量，留空不投递到群" />
        <template #hint>要在原群展示任务摘要，可填 <code v-pre>{{#sys.conversationId#}}</code>。</template>
      </WfField>
    </div>
    <div class="wf-config-section">
      <WfField title="交付要求" foldable>
        <textarea aria-label="交付要求" v-model.lazy="resultSchema" rows="8" spellcheck="false" />
        <template #hint>交付时按 JSON Schema 校验 result。拒绝时回传 reason，后续可按 outcome 分支。</template>
      </WfField>
      <WfField title="处理时限（秒）">
        <div class="deadlines">
          <label>提醒<input aria-label="提醒" v-model.number="model.remindAfterSeconds" type="number" min="0" /></label>
          <label>升级到主管<input aria-label="升级" v-model.number="model.escalateAfterSeconds" type="number" min="0"
            @input="model.onEscalation = 'DEPARTMENT_LEADER'" /></label>
          <label>截止<input aria-label="截止" v-model.number="model.timeoutSeconds" type="number" min="1" /></label>
        </div>
        <template #hint>提醒和升级设为 0 可关闭。截止时终止流程。</template>
      </WfField>
      <p v-if="issue" role="alert">{{ issue }}</p>
    </div>
  </div>
</template>

<style scoped>
.org-task { font-size: 13px; color: var(--foreground); }
.org-task input:not([type=checkbox]), .org-task select, .org-task textarea, .org-task button {
  box-sizing: border-box; padding: 7px 9px; border: 1px solid var(--wf-config-border, var(--border));
  background: var(--wf-config-surface, var(--background)); color: inherit; border-radius: 6px;
  width: 100%; min-width: 0; margin: 3px 0; font: inherit;
}
.org-task textarea { font: 12px/1.6 ui-monospace, monospace; resize: vertical; }
.org-task button { color: var(--wf-config-accent-text); background: var(--wf-config-accent-bg); cursor: pointer; }
.org-task button:disabled { opacity: .55; cursor: default; }
.org-task [role=alert] { color: var(--destructive); margin: 4px 0; }
.search, .deadlines { display: grid; gap: 8px; grid-template-columns: 1fr auto; }
.deadlines { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.preview { padding: 10px; border-radius: 6px; background: var(--muted); }
.preview strong { display: block; margin-top: 6px; }
.preview p { margin: 2px 0; font-size: 12px; color: var(--muted-foreground); }
</style>
