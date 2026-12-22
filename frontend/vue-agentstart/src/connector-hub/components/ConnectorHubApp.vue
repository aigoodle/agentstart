<script setup lang="ts">
import { Cable } from '@lucide/vue';
import { Button as AsShadcnButton } from '../../ui/shadcn/button';
import { Input as AsShadcnInput } from '../../ui/shadcn/input';
import { ShadcnSelect as AsShadcnSelect } from '../../ui/components/ShadcnSelect';

import { computed, onMounted, ref } from 'vue';

import { createAgentStartClient, type AgentStartClient } from '../../client';
import { useAgentStartClient } from '../../client/vue';
import {
  mergeAgentStartHeaders,
  type AgentStartHeaders,
  useAgentStartConfig,
} from '../../config';
import { Button, Card, Tag } from '../../ui';
import type {
  ConnectorAction,
  ConnectorConnection,
  ConnectorDefinition,
  ConnectorExecutionRecord,
  ConnectorInstallation,
} from '../types';
import ConnectorActionTestDrawer from './ConnectorActionTestDrawer.vue';
import ConnectorConnectionModal from './ConnectorConnectionModal.vue';
import ConnectorDetailDrawer from './ConnectorDetailDrawer.vue';

type HubTab = 'connectors' | 'executions';

const props = defineProps<{
    apiBase?: string;
    headers?: AgentStartHeaders;
    tenantId?: string;
    client?: AgentStartClient;
  }>();

const global = useAgentStartConfig();
const injected = useAgentStartClient();
const client =
  props.client ??
  injected ??
  createAgentStartClient({
    baseUrl: props.apiBase ?? global.apiBase ?? '/api',
    getTenant: () => props.tenantId,
    headers: () => mergeAgentStartHeaders(global.headers, props.headers),
  });

// -------- state
const tab = ref<HubTab>('connectors');
const connectors = ref<ConnectorDefinition[]>([]);
const installations = ref<ConnectorInstallation[]>([]);
const connections = ref<ConnectorConnection[]>([]);
const executions = ref<ConnectorExecutionRecord[]>([]);
const loading = ref(false);
const error = ref('');
const search = ref('');
const source = ref('全部');

const selected = ref<ConnectorDefinition>();
const action = ref<ConnectorAction>();
const testing = ref(false);
const connectionOpen = ref(false);
const detailsOpen = ref(false);
const editingConnection = ref<ConnectorConnection>();

// -------- computed
const installation = computed(() =>
  selected.value ? installationOf(selected.value) : undefined,
);
const connectorConnections = computed(() =>
  connections.value.filter((c) => c.installationId === installation.value?.id),
);
const filtered = computed(() =>
  connectors.value.filter(
    (c) =>
      (source.value === '全部' || c.key.provider === source.value) &&
      (!search.value ||
        `${c.name} ${c.description ?? ''} ${c.key.connectorId}`
          .toLowerCase()
          .includes(search.value.toLowerCase())),
  ),
);
const sources = computed(() => [
  '全部',
  ...new Set(connectors.value.map((c) => c.key.provider)),
]);

// -------- helpers
function isPlugin(c: ConnectorDefinition) {
  return c.key.provider === 'plugin' || c.metadata?.kind === 'PLUGIN';
}
function installationOf(c: ConnectorDefinition) {
  return installations.value.find(
    (i) =>
      i.provider === c.key.provider && i.connectorId === c.key.connectorId,
  );
}
function riskClass(level?: string) {
  switch ((level ?? '').toUpperCase()) {
    case 'READ':
      return 'is-read';
    case 'DESTRUCTIVE':
      return 'is-destructive';
    default:
      return 'is-write';
  }
}
function statusClass(status?: string) {
  const s = (status ?? '').toLowerCase();
  if (s.includes('success') || s === 'ok') return 'is-success';
  if (s.includes('fail') || s.includes('error')) return 'is-danger';
  return 'is-neutral';
}

// -------- data loading
async function load() {
  loading.value = true;
  error.value = '';
  try {
    [connectors.value, installations.value, connections.value] =
      await Promise.all([
        client.connectors.list(),
        client.connectors.listInstallations(props.tenantId),
        client.connectors.listConnections(props.tenantId),
      ]);
    if (connectors.value.length && installations.value.length === 0) {
      installations.value = await client.connectors.synchronize(
        props.tenantId,
      );
    }
  } catch (e: any) {
    error.value = e?.message ?? '加载失败';
  } finally {
    loading.value = false;
  }
}
async function refresh() {
  await client.connectors.refresh();
  await client.connectors.synchronize(props.tenantId);
  await load();
}
async function toggle(c: ConnectorDefinition) {
  const i = installationOf(c);
  if (!i) {
    await client.connectors.synchronize(props.tenantId);
    return load();
  }
  await client.connectors.setInstallationEnabled(i.id, !i.enabled, props.tenantId);
  await load();
}
async function openConnection(
  c: ConnectorDefinition,
  connection?: ConnectorConnection,
) {
  selected.value = c;
  editingConnection.value = connection;
  if (!installationOf(c)) {
    installations.value = await client.connectors.synchronize(props.tenantId);
  }
  connectionOpen.value = true;
}
function test(c: ConnectorDefinition, a: ConnectorAction) {
  selected.value = c;
  action.value = a;
  testing.value = true;
}
function details(c: ConnectorDefinition) {
  selected.value = c;
  detailsOpen.value = true;
}
async function loadExecutions() {
  try {
    executions.value = await client.connectors.listExecutions({
      tenantId: props.tenantId,
      limit: 100,
    });
  } catch (e: any) {
    error.value = e?.message ?? '加载审计失败';
  }
}
async function openAudits() {
  tab.value = 'executions';
  await loadExecutions();
}

onMounted(load);
</script>

<template>
  <div class="ch-root">
    <!-- 页面头部 -->
    <div class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo" aria-hidden="true"><Cable /></div>
        <div class="as-page-header-text">
          <div class="as-page-title">Connector 中心</div>
          <div class="as-page-subtitle">
            业务连接器 · 凭据管理 · 执行记录
          </div>
        </div>
      </div>

      <div class="as-page-header-controls">
        <AsShadcnButton variant="default" @click="refresh">
          刷新并同步
        </AsShadcnButton>
      </div>
    </div>

    <!-- 页签 -->
    <div class="as-filter-tabs ch-tabs" role="group" aria-label="连接器视图">
      <AsShadcnButton variant="ghost"
        :aria-pressed="tab === 'connectors'"
        @click="tab = 'connectors'"
      >
        业务连接器
      </AsShadcnButton>
      <AsShadcnButton variant="ghost"
        :aria-pressed="tab === 'executions'"
        @click="openAudits"
      >
        执行审计
      </AsShadcnButton>
    </div>

    <div v-if="error" class="ch-alert">{{ error }}</div>

    <!-- 连接器目录 -->
    <template v-if="tab === 'connectors'">
      <div class="ch-filters">
        <AsShadcnInput
          v-model="search"
          class="ch-input ch-search"
          placeholder="搜索连接器、描述或 ID"
        />
        <AsShadcnSelect v-model="source" class="ch-input ch-select">
          <option v-for="s in sources" :key="s">{{ s }}</option>
        </AsShadcnSelect>
        <span class="ch-count">{{ filtered.length }} 个连接器</span>
      </div>

      <div v-if="loading" class="ch-state">加载中…</div>
      <div v-else-if="filtered.length === 0" class="ch-state">
        没有匹配的连接器
      </div>
      <div v-else class="as-management-grid">
        <Card variant="management"
          v-for="c in filtered"
          :key="`${c.key.provider}:${c.key.connectorId}`"
          class="ch-card"
          :interactive="false"
          :title="c.name"
          :subtitle="`${c.key.provider} · ${c.version}`"
          :description="c.description"
        >
          <template #icon>
            <span class="ch-icon">{{ c.icon || '🔌' }}</span>
          </template>

          <template #badge>
            <Tag :color="isPlugin(c) || installationOf(c)?.enabled ? 'green' : undefined">{{ isPlugin(c) ? '全租户可用' : installationOf(c)?.enabled ? '已启用' : '已禁用' }}</Tag>
          </template>

          <template #default>
            <div class="ch-badges">
              <Tag v-if="c.metadata?.kind === 'PLUGIN'">{{ c.metadata.runtime === 'JAVA' ? 'Java 插件' : '独立服务插件' }}</Tag>
              <Tag>{{ c.category || '其他' }}</Tag>
            <Tag>{{ c.trustLevel || 'UNTRUSTED' }}</Tag>
            <Tag>{{ c.actions.length }} Actions</Tag>
          </div>

          <div class="ch-action-list">
            <AsShadcnButton variant="ghost"
              v-for="a in c.actions.slice(0, 4)"
              :key="a.id"
              class="ch-action"
              @click="test(c, a)"
            >
              <span>{{ a.name }}</span>
              <small :class="['ch-risk', riskClass(a.riskLevel)]">
                {{ a.riskLevel || 'WRITE' }}
              </small>
              </AsShadcnButton>
            </div>
          </template>

          <template #actions>
            <Button size="small" @click="details(c)">查看详情</Button>
            <Button size="small" @click="openConnection(c)">
              + 新建连接
            </Button>
            <Button v-if="!isPlugin(c)" size="small" @click="toggle(c)">
              {{ installationOf(c)?.enabled ? '禁用' : '启用' }}
            </Button>
          </template>
        </Card>
      </div>
    </template>

    <!-- 执行审计 -->
    <div v-else class="ch-audit">
      <div class="ch-audit-toolbar">
        <AsShadcnButton variant="outline" @click="loadExecutions">刷新执行记录</AsShadcnButton>
      </div>
      <div v-if="executions.length === 0" class="ch-state">暂无 Connector 执行记录</div>
      <table v-else>
        <thead>
          <tr>
            <th>时间</th>
            <th>连接器 / Action</th>
            <th>来源</th>
            <th>状态</th>
            <th>耗时</th>
            <th>错误</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="e in executions" :key="e.id">
            <td>{{ e.createdAt || '-' }}</td>
            <td>{{ e.connectorId }} / {{ e.actionId }}</td>
            <td>{{ e.agentId ? 'Agent' : e.workflowId ? 'Workflow' : 'API' }}</td>
            <td>
              <span class="ch-pill" :class="statusClass(e.status)">
                {{ e.status }}
              </span>
            </td>
            <td>{{ e.durationMs ?? '-' }} ms</td>
            <td :class="{ 'ch-error-cell': e.errorMessage }">
              {{ e.errorMessage || '-' }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <ConnectorDetailDrawer
      v-model:open="detailsOpen"
      :connector="selected"
      :installation="installation"
      :connections="connectorConnections"
      @test="(a) => selected && test(selected, a)"
      @connection="(c) => selected && openConnection(selected, c)"
      @toggle="selected && toggle(selected)"
    />
    <ConnectorActionTestDrawer
      v-model:open="testing"
      :client="client"
      :connector="selected"
      :action="action"
      :tenant-id="tenantId"
    />
    <ConnectorConnectionModal
      v-model:open="connectionOpen"
      :client="client"
      :connector="selected"
      :installation="installation"
      :connection="editingConnection"
      :tenant-id="tenantId"
      @saved="load"
    />
  </div>
</template>

<style scoped>
/* -------- 页面骨架（对齐 ProviderHubShell 的全页布局语言） -------- */
.ch-root {
  display: flex;
  flex-direction: column;
  gap: 20px;
  box-sizing: border-box;
  padding: var(--as-page-space);
  color: var(--foreground);
}
.ch-root > .as-page-header { margin-bottom: 0; }

.ch-tabs { border-bottom: 1px solid var(--border); }

/* -------- 错误提示条 -------- */
.ch-alert {
  padding: 10px 14px;
  font-size: 13px;
  color: #b91c1c;
  background: #fef2f2;
  border: 1px solid #fecaca;
  border-radius: 8px;
}
.dark .ch-alert {
  color: #fca5a5;
  background: rgba(220, 38, 38, 0.15);
  border-color: rgba(220, 38, 38, 0.35);
}

/* -------- 过滤栏 -------- */
.ch-filters {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.ch-filters :deep(.as-select-field) { width: min(100%, 190px); }
.ch-search {
  width: 280px;
  max-width: 100%;
}
.ch-search::placeholder {
  color: var(--muted-foreground);
}
.ch-select {
  cursor: pointer;
}
.ch-count {
  margin-left: auto;
  font-size: 13px;
  color: var(--muted-foreground);
}
/* -------- 加载中 / 空状态 -------- */
.ch-state {
  padding: 48px 0;
  text-align: center;
  font-size: 13px;
  color: var(--muted-foreground);
}

/* -------- 连接器卡片网格 -------- */
.ch-icon {
  font-size: 22px;
}

.ch-badges {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
/* -------- Action 快捷测试列表 -------- */
.ch-action-list {
  display: grid;
  gap: 6px;
}
.ch-action {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  font-size: 13px;
  text-align: left;
  color: var(--foreground);
  background: var(--muted);
  border: 1px solid var(--border);
  border-radius: 8px;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    background 0.15s ease;
}
.ch-action:hover {
  border-color: #a5b4fc;
  background: #eef2ff;
}
.dark .ch-action {
  background: #191919;
  border-color: #2d2d2d;
  color: #f3f4f6;
}
.dark .ch-action:hover {
  border-color: #6366f1;
  background: rgba(99, 102, 241, 0.12);
}
.ch-risk {
  font-size: 11px;
  font-weight: 600;
}
.ch-risk.is-read {
  color: #059669;
}
.ch-risk.is-write {
  color: #b45309;
}
.ch-risk.is-destructive {
  color: #dc2626;
}
.dark .ch-risk.is-read {
  color: #34d399;
}
.dark .ch-risk.is-write {
  color: #fbbf24;
}
.dark .ch-risk.is-destructive {
  color: #f87171;
}

/* -------- 按钮 -------- */
/* -------- 状态徽章 -------- */
.ch-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  font-size: 11px;
  font-weight: 500;
  border-radius: 10px;
  white-space: nowrap;
}
.ch-pill.is-on,
.ch-pill.is-success {
  color: #059669;
  background: #ecfdf5;
}
.ch-pill.is-off,
.ch-pill.is-neutral {
  color: var(--muted-foreground);
  background: var(--muted);
}
.ch-pill.is-danger {
  color: #dc2626;
  background: #fef2f2;
}
.dark .ch-pill.is-on,
.dark .ch-pill.is-success {
  color: #34d399;
  background: rgba(16, 185, 129, 0.15);
}
.dark .ch-pill.is-off,
.dark .ch-pill.is-neutral {
  color: var(--muted-foreground);
  background: #2d2d2d;
}
.dark .ch-pill.is-danger {
  color: #f87171;
  background: rgba(220, 38, 38, 0.15);
}

/* -------- 执行审计表格 -------- */
.ch-audit {
  overflow: auto;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 12px;
}
.ch-audit-toolbar { padding: 12px; border-bottom: 1px solid var(--border); }
.ch-audit-switch, .ch-audit-filters { display: flex; gap: 8px; flex-wrap: wrap; }
.ch-audit-filters { margin-top: 10px; }
.ch-audit-filters .ch-input { min-width: 120px; flex: 1; }
.ch-audit-details { min-width: 220px; max-width: 420px; overflow-wrap: anywhere; }
.ch-muted { margin-top: 3px; color: var(--muted-foreground); font-size: 11px; }
.ch-audit table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.ch-audit th {
  text-align: left;
  padding: 10px 14px;
  font-size: 12px;
  font-weight: 600;
  color: var(--muted-foreground);
  background: var(--muted);
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}
.ch-audit td {
  padding: 10px 14px;
  border-bottom: 1px solid var(--border);
  color: var(--foreground);
  vertical-align: top;
}
.ch-audit tbody tr:last-child td {
  border-bottom: 0;
}
.ch-audit tbody tr:hover td {
  background: var(--muted);
}
.ch-error-cell {
  color: #dc2626;
  max-width: 260px;
}
.dark .ch-audit {
  background: #1f1f1f;
  border-color: #2d2d2d;
}
.dark .ch-audit th {
  background: #191919;
  border-bottom-color: #2d2d2d;
  color: var(--muted-foreground);
}
.dark .ch-audit td {
  border-bottom-color: #2d2d2d;
  color: var(--muted-foreground);
}
.dark .ch-audit tbody tr:hover td {
  background: #191919;
}
.dark .ch-error-cell {
  color: #f87171;
}
</style>
