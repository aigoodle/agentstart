<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { createAgentStartClient } from '../../../client';
import type { AgentVersion } from '../../../client/agents';
import { useAgentStartClient } from '../../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../../config';
import { agentModes, type AgentMode } from '../utils/agent';
import WfField from '../WfField.vue';

defineProps<{ allowDelegation?: boolean }>();
const model = defineModel<any>({ required: true });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers),
});
const mode = computed<AgentMode>(() => model.value.agentSource ?? 'INLINE');
const apps = ref<Array<{ id: string; name: string; description?: string }>>([]);
const peers = ref<Array<{ id: string; name: string }>>([]);
const versions = reactive<Record<string, AgentVersion[]>>(Object.create(null));
const error = ref('');
const busy = ref(false);
const targets = computed<any[]>(() => mode.value === 'AUTO' ? model.value.candidates ?? [] : [model.value]);

async function loadVersions(appId: string) {
  if (!appId || versions[appId]) return;
  try {
    versions[appId] = (await client.agents.listVersions(appId)).filter(item => item.status !== 'DISABLED');
  } catch { error.value = '无法读取版本，请检查应用权限。'; }
}
let loadIndex = 0;
async function openDelegates(event: Event) {
  if (!(event.target as HTMLDetailsElement).open) return;
  model.value.delegateAgentIds ??= [];
  await refresh();
}
async function refresh() {
  const index = ++loadIndex;
  busy.value = true;
  error.value = '';
  const [local, remote] = await Promise.allSettled([
    mode.value === 'A2A' ? [] : Promise.resolve().then(() => client.agents.list()),
    mode.value === 'PUBLISHED' || mode.value === 'INLINE' ? [] : Promise.resolve().then(() => client.agents.listPeers()),
  ]);
  if (index !== loadIndex) return;
  busy.value = false;
  apps.value = local.status === 'fulfilled' ? local.value.filter(app => app.published !== false && (!app.mode || app.mode.toLowerCase() === 'agent')) : [];
  peers.value = remote.status === 'fulfilled' ? remote.value : [];
  if (local.status === 'rejected' || remote.status === 'rejected') error.value = '部分目标无法加载，请检查服务和应用权限。';
  for (const item of targets.value) if (item.appId) void loadVersions(item.appId);
}
watch(mode, value => {
  if (value === 'INLINE') return;
  if (value === 'AUTO' && !Array.isArray(model.value.candidates)) model.value.candidates = [];
  void refresh();
}, { immediate: true });

function selectMode(value: AgentMode) {
  if (value === mode.value) return;
  model.value.agentSource = value;
  Object.assign(model.value, { appId: '', versionId: '', peerId: '', targetName: '' });
}
function targetValue(item: any) {
  return item.peerId ? 'peer:' + item.peerId : item.appId ? 'app:' + item.appId : '';
}
async function selectTarget(item: any, event: Event) {
  const key = (event.target as HTMLSelectElement).value;
  const id = key.slice(key.indexOf(':') + 1);
  Object.assign(item, { appId: '', peerId: '', versionId: '' });
  const remote = key.startsWith('peer:');
  const app = apps.value.find(entry => entry.id === id);
  item.targetName = remote ? peers.value.find(entry => entry.id === id)?.name : app?.name;
  if (mode.value === 'AUTO') item.description = (!remote && app?.description) || item.targetName || '';
  if (remote) { item.peerId = id; return; }
  item.appId = id;
  await loadVersions(id);
  if (item.appId === id && !item.versionId) item.versionId = versions[id]?.find(entry => entry.status === 'ACTIVE')?.id;
}
</script>

<template>
  <div class="routing">
    <WfField title="Agent 来源">
      <div class="modes">
        <button v-for="option in agentModes" :key="option.key" type="button" :aria-pressed="mode === option.key"
          @click="selectMode(option.key)">{{ option.label }}</button>
      </div>
    </WfField>
    <details v-if="mode === 'INLINE' && allowDelegation" @toggle="openDelegates">
      <summary>可委派的 Agent · {{ model.delegateAgentIds?.length ?? 0 }}</summary>
      <small>模型可按需调用这些 Agent 的当前发布版本。需要人工审批的任务请使用“下一位 Agent”。</small>
      <small v-if="busy">正在读取 Agent…</small>
      <small v-else-if="error" class="error">{{ error }}</small>
      <small v-else-if="!apps.length">暂无可用 Agent</small>
      <label v-for="app in apps" :key="app.id" class="delegate">
        <input v-model="model.delegateAgentIds" type="checkbox" :value="app.id" />{{ app.name }}
      </label>
      <label v-for="id in (model.delegateAgentIds ?? []).filter((id: string) => !apps.some(app => app.id === id))" :key="id" class="delegate">
        <input v-model="model.delegateAgentIds" type="checkbox" :value="id" />{{ id }}（待核对）
      </label>
    </details>
    <template v-if="mode !== 'INLINE'">
      <small v-if="mode === 'AUTO'">按输入和适用场景选一位执行。只有一位时直接调用。</small>
      <small v-else-if="mode === 'PUBLISHED'">锁定已发布版本，沿用其模型、工具和审批规则。</small>
      <small v-if="mode === 'A2A' || mode === 'AUTO'">选中 A2A 时，输入文本会发送至对应远程服务。</small>
      <div v-for="(item, index) in targets" :key="index" class="target">
        <div v-if="mode === 'AUTO'" class="row">
          <strong>候选 {{ index + 1 }}</strong>
          <button type="button" class="link" @click="model.candidates.splice(index, 1)">移除</button>
        </div>
        <select :value="targetValue(item)" aria-label="选择执行目标" @change="selectTarget(item, $event)">
          <option disabled value="">选择执行目标</option>
          <optgroup v-if="apps.length" label="本地 Agent">
            <option v-for="app in apps" :key="app.id" :value="'app:' + app.id">{{ app.name }}</option>
          </optgroup>
          <optgroup v-if="peers.length" label="远程 A2A">
            <option v-for="peer in peers" :key="peer.id" :value="'peer:' + peer.id">{{ peer.name }}</option>
          </optgroup>
        </select>
        <small v-if="!busy && targetValue(item) && !(item.peerId ? peers.some(p => p.id === item.peerId) : apps.some(a => a.id === item.appId))" class="error">目标不可用，请重新选择。</small>
        <template v-if="item.appId">
          <select v-model="item.versionId" aria-label="已发布版本">
            <option v-for="v in versions[item.appId]" :key="v.id" :value="v.id">
              v{{ v.versionNumber }} · {{ v.status === 'ACTIVE' ? '当前版本' : '历史版本' }}
            </option>
          </select>
          <small v-if="versions[item.appId] && !versions[item.appId].some(v => v.id === item.versionId)" class="error">无可用版本或原版本已禁用，请检查发布状态。</small>
        </template>
        <textarea v-if="mode === 'AUTO'" v-model="item.description" rows="2" maxlength="1000" aria-label="适用场景" placeholder="适用场景，例如处理订单退款与退货查询" />
      </div>
      <button v-if="mode === 'AUTO'" type="button" :disabled="targets.length >= 16" @click="model.candidates.push({ description: '' })">＋ 添加候选 Agent</button>
      <small v-if="busy">正在读取目标…</small>
      <small v-else-if="error" class="error">{{ error }}</small>
      <small v-else-if="!apps.length && !peers.length">{{ mode === 'A2A' ? '当前租户尚未配置 A2A 服务。' : '暂无可用目标，请先发布 Agent 或配置远程服务。' }}</small>
      <button v-if="!busy" type="button" class="link" @click="refresh">刷新目标</button>
    </template>
  </div>
</template>

<style scoped>
.routing, .target { display: grid; gap: 8px; min-width: 0; grid-template-columns: minmax(0, 1fr); }
.modes { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; }
.target { padding: 10px; border: 1px solid var(--border); border-radius: 8px; }
.row { display: flex; justify-content: space-between; align-items: center; font-size: 12px; }
select, textarea, button { color: inherit; font: inherit; font-size: 13px; border: 1px solid var(--border); border-radius: 6px; background: var(--background); padding: 7px 9px; min-width: 0; }
button, summary { cursor: pointer; }
summary { font-size: 13px; }
.delegate { display: flex; gap: 8px; font-size: 12px; margin-top: 7px; align-items: center; overflow-wrap: anywhere; }
button[aria-pressed=true], button:hover { border-color: var(--wf-accent, #7c3aed); background: color-mix(in srgb, var(--wf-accent, #7c3aed) 8%, transparent); }
button.link { color: var(--wf-accent, #7c3aed); border: none; justify-self: start; padding: 2px; font-size: 12px; }
small { color: var(--muted-foreground); font-size: 12px; line-height: 1.6; }
.error { color: var(--destructive); }
</style>
