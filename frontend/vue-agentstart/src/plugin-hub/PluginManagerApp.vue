<script setup lang="ts">
import { AudioLines, Clapperboard, Image, Puzzle, RefreshCw, ScanText, Search, Video } from '@lucide/vue';
import { message } from '../ui/message';
import { Button as AsShadcnButton } from '../ui/shadcn/button';

import {computed, onMounted, ref} from 'vue';
import {createAgentStartClient} from '../client';
import {useAgentStartClient} from '../client/vue';
import {mergeAgentStartHeaders, useAgentStartConfig} from '../config';
import ConnectorActionTestDrawer from '../connector-hub/components/ConnectorActionTestDrawer.vue';
import ConnectorConnectionModal from '../connector-hub/components/ConnectorConnectionModal.vue';
import type {
  ConnectorAction,
  ConnectorConnection,
  ConnectorDefinition,
  ConnectorInstallation
} from '../connector-hub/types';
import { Button, Card, Input, Tag } from '../ui';

const props = withDefaults(defineProps<{ tenantId?: string; title?: string }>(), {title: '插件管理'});
const global = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: global.apiBase ?? '/api',
  headers: () => mergeAgentStartHeaders(global.headers)
});
const plugins = ref<ConnectorDefinition[]>([]);
const installations = ref<ConnectorInstallation[]>([]);
const connections = ref<ConnectorConnection[]>([]);
const loading = ref(false);
const syncing = ref(false);
const error = ref('');
const query = ref('');
const category = ref('ALL');
const selected = ref<ConnectorDefinition>();
const editingConnection = ref<ConnectorConnection>();
const settingDefault = ref('');
const selectedAction = ref<ConnectorAction>();
const configOpen = ref(false);
const testOpen = ref(false);
const categories = computed(() => ['ALL', ...new Set(plugins.value.map(p => p.category || 'other'))]);
const rows = computed(() => plugins.value.filter(p => (category.value === 'ALL' || (p.category || 'other') === category.value) && (!query.value || `${p.name} ${p.description} ${p.key.connectorId}`.toLowerCase().includes(query.value.toLowerCase()))));
const configuredCount = computed(() => plugins.value.filter(p => connectionsOf(p).some(c => c.status === 'CONFIGURED')).length);
const actionCount = computed(() => plugins.value.reduce((sum, p) => sum + p.actions.length, 0));

function installationOf(p?: ConnectorDefinition) {
  return p && installations.value.find(i => i.provider === p.key.provider && i.connectorId === p.key.connectorId);
}

function supportsDefault(p: ConnectorDefinition) {
  return p.actions.some(action => action.metadata?.useDefaultConnection === true);
}

function connectionsOf(p: ConnectorDefinition) {
  const i = installationOf(p);
  return i ? connections.value.filter(c => c.installationId === i.id) : [];
}

function connectionOf(p: ConnectorDefinition) {
  const all = connectionsOf(p);
  if (!supportsDefault(p)) return all[0];
  const configured = all.filter(c => c.status === 'CONFIGURED');
  return configured.length === 1 ? configured[0] : configured.find(c => c.defaultConnection);
}

async function setDefault(connection: ConnectorConnection) {
  if (settingDefault.value) return;
  settingDefault.value = connection.id;
  try {
    await client.connectors.setDefaultConnection(connection.id);
    connections.value = await client.connectors.listConnections(props.tenantId);
    message.success('默认配置已更新');
  } catch (e: any) {
    message.error(e?.message ?? '设置默认配置失败');
  } finally {
    settingDefault.value = '';
  }
}

async function load(sync = false) {
  loading.value = !sync;
  syncing.value = sync;
  error.value = '';
  try {
    const catalog = await (sync ? client.connectors.refresh() : client.connectors.list());
    plugins.value = catalog.filter(item => item.key.provider === 'plugin' || item.metadata?.kind === 'PLUGIN');
    installations.value = await client.connectors.listInstallations(props.tenantId);
    connections.value = await client.connectors.listConnections(props.tenantId);
  } catch (e: any) {
    error.value = e?.message ?? '插件加载失败';
  } finally {
    loading.value = false;
    syncing.value = false;
  }
}

async function configure(p: ConnectorDefinition, connection?: ConnectorConnection) {
  try {
    // Legacy installation rows serve only as tenant configuration containers.
    if (!installationOf(p)) installations.value = await client.connectors.synchronize(props.tenantId);
    if (!installationOf(p)) throw new Error('创建租户配置记录失败');
    selected.value = p;
    editingConnection.value = connection;
    configOpen.value = true;
  } catch (e: any) {
    message.error(e?.message ?? '加载配置失败');
  }
}

function testAction(p: ConnectorDefinition, a: ConnectorAction) {
  selected.value = p;
  selectedAction.value = a;
  testOpen.value = true;
}

onMounted(() => load());
</script>

<template>
  <div class="ph as-management">
    <!-- 页面头部 -->
    <div class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo" aria-hidden="true"><Puzzle /></div>
        <div class="as-page-header-text">
          <div class="as-page-title">插件管理</div>
          <div class="as-page-subtitle">
            所有租户都可使用插件，模型、参数和凭证由各租户独立配置。
          </div>
        </div>
      </div>

      <div class="as-page-header-controls">
        <Input v-model:value="query" class="as-management-search" allow-clear placeholder="搜索名称、描述或插件 ID" aria-label="搜索名称、描述或插件 ID">
          <template #prefix><Search :size="16" /></template>
        </Input>
        <Button type="primary" :loading="syncing" @click="load(true)"><RefreshCw v-if="!syncing" />同步插件目录</Button>
      </div>
    </div>

    <section class="ph-stats">
      <div><b>{{ plugins.length }}</b><span>已发现插件</span></div>
      <div><b>{{ configuredCount }}</b><span>当前租户已配置</span></div>
      <div><b>{{ connections.length }}</b><span>连接配置</span></div>
      <div><b>{{ actionCount }}</b><span>可用操作</span></div>
    </section>
    <section class="ph-toolbar as-management-toolbar">
      <div class="as-filter-tabs" role="group" aria-label="插件分类">
        <AsShadcnButton variant="ghost" v-for="item in categories" :key="item" :aria-pressed="category===item" @click="category=item">
          {{ item === 'ALL' ? '全部' : item }}
        </AsShadcnButton>
      </div>
    </section>
    <div v-if="error" class="ph-alert"><b>加载失败</b><span>{{ error }}</span>
      <AsShadcnButton variant="ghost" @click="load()">重试</AsShadcnButton>
    </div>
    <div v-if="loading" class="ph-loading"><span></span>
      <p>正在读取插件目录…</p></div>
    <div v-else-if="!rows.length" class="ph-empty as-management-empty">
      <Puzzle :size="32" />
      <h3>没有找到插件</h3>
      <p>请确认插件 JAR 已加入后端运行时，或调整当前筛选条件。</p></div>
    <section v-else class="ph-grid as-management-grid">
      <Card variant="management"
        v-for="p in rows"
        :key="p.key.connectorId"
        class="ph-card"
        :title="p.name"
        :subtitle="p.key.connectorId"
        :description="p.description || '此插件暂未提供说明。'"
      >
        <template #icon>
          <span v-if="p.icon && p.icon !== '🧩'" class="ph-icon">{{ p.icon }}</span>
          <Image v-else-if="p.key.connectorId === 'media.image'" />
          <Video v-else-if="p.key.connectorId === 'media.video'" />
          <AudioLines v-else-if="p.key.connectorId === 'media.audio'" />
          <ScanText v-else-if="p.key.connectorId === 'vision.ocr'" />
          <Clapperboard v-else-if="p.key.connectorId === 'media.compose'" />
          <Puzzle v-else />
        </template>
        <template #badge>
          <Tag color="green">全租户可用</Tag>
        </template>
        <template #default>
          <div class="ph-badges">
            <Tag>{{ p.metadata?.runtime === 'JAVA' ? 'Java Plugin' : 'Remote HTTP' }}</Tag>
            <Tag>v{{ p.version || '-' }}</Tag>
            <Tag>{{ p.category || 'other' }}</Tag>
          </div>
          <div class="ph-actions-list">
            <div v-for="a in p.actions" :key="a.id">
              <span><b>{{ a.name }}</b><small v-if="a.description !== a.name">{{ a.description || a.id }}</small></span>
              <Tag :color="a.riskLevel === 'DESTRUCTIVE' ? 'red' : a.riskLevel === 'WRITE' ? 'orange' : 'blue'">{{ a.riskLevel || 'READ' }}</Tag>
              <Button size="small" @click="testAction(p,a)">试运行</Button>
            </div>
          </div>
          <div v-if="supportsDefault(p) && connectionsOf(p).length" class="ph-actions-list">
            <div v-for="c in connectionsOf(p)" :key="c.id">
              <span>
                <b>{{ c.name }}</b>
                <small>{{ c.status !== 'CONFIGURED' ? '配置不可用' : c.credentialsConfigured ? '已保存凭证' : '未设置凭证' }}</small>
              </span>
              <Tag v-if="c.defaultConnection && c.status === 'CONFIGURED'" color="green">默认配置</Tag>
              <Button v-else-if="c.status === 'CONFIGURED'" size="small" :disabled="!!settingDefault"
                      :loading="settingDefault === c.id" @click="setDefault(c)">设为默认</Button>
              <Button size="small" @click="configure(p, c)">编辑</Button>
            </div>
          </div>
        </template>
        <template #meta>
          <div class="ph-connection">
            <span :class="{ready:connectionOf(p)}">{{ connectionOf(p) ? '✓' : '!' }}</span>
            <div v-if="supportsDefault(p) && connectionsOf(p).length">
              <b v-if="connectionOf(p)">{{ connectionOf(p)?.defaultConnection ? '默认' : '自动使用唯一配置' }} · {{ connectionOf(p)?.name }}</b>
              <b v-else>请设置可用的默认配置</b>
              <small>{{ p.key.connectorId === 'vision.ocr' ? '知识库、工作流与试运行共用' : '未指定连接时使用' }}</small>
            </div>
            <div v-else>
              <b>{{ connectionOf(p)?.name || '尚未配置插件' }}</b>
              <small>{{ connectionOf(p) ? `${connectionOf(p)?.status} · 凭证${connectionOf(p)?.credentialsConfigured ? '已配置' : '未配置'}` : '配置 API Key、账号或插件参数' }}</small>
            </div>
          </div>
        </template>
        <template #actions>

            <Button size="small" type="primary" @click="configure(p, supportsDefault(p) ? undefined : connectionOf(p))">
              {{ !connectionsOf(p).length ? '立即配置' : supportsDefault(p) ? '新增配置' : '修改配置' }}
            </Button>

        </template>
      </Card>
    </section>
    <ConnectorConnectionModal v-model:open="configOpen" :client="client" :connector="selected"
                              :installation="installationOf(selected)" :connection="editingConnection"
                              :tenant-id="tenantId" @saved="load()"/>
    <ConnectorActionTestDrawer v-model:open="testOpen" :client="client" :connector="selected" :action="selectedAction"
                               :tenant-id="tenantId"/>
  </div>
</template>

<style scoped>
.ph {
  --panel: var(--card);
  --soft: var(--muted);
  --line: var(--border);
  --text: var(--foreground);
  --plugin-muted: var(--muted-foreground);
  --plugin-primary: var(--as-highlight);
}
.ph-stats {
  display: grid;
  grid-template-columns:repeat(4, 1fr);
  margin: 0 0 20px;
  border: 1px solid var(--line);
  border-radius: var(--as-card-radius);
  background: var(--panel)
}

.ph-stats div {
  display: grid;
  gap: 3px;
  padding: 16px 20px;
  border-right: 1px solid var(--line)
}

.ph-stats div:last-child {
  border: 0
}

.ph-stats b {
  font-size: 21px
}

.ph-stats span {
  color: var(--plugin-muted);
  font-size: 12px
}

.ph-grid {
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 374px), 1fr));
}
.ph-icon { font-size: 22px; }
.ph-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px
}

.ph-actions-list {
  display: grid;
  gap: 7px;
  margin: 14px 0 0
}

.ph-actions-list > div {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: 8px;
  background: var(--soft)
}

.ph-actions-list span {
  display: grid;
  min-width: 0;
  flex: 1
}

.ph-actions-list b {
  overflow-wrap: anywhere;
  font-size: 12px
}

.ph-actions-list small {
  overflow: hidden;
  color: var(--plugin-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap
}

.ph-connection {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0
}

.ph-connection > span {
  display: grid;
  width: 25px;
  height: 25px;
  place-items: center;
  border-radius: 50%;
  color: var(--as-highlight);
  background: var(--as-selection-bg)
}

.ph-connection > span.ready {
  color: color-mix(in srgb, #10b981 60%, var(--foreground));
  background: color-mix(in srgb, currentColor 12%, var(--panel))
}

.ph-connection div {
  display: grid;
  min-width: 0
}

.ph-connection b {
  overflow-wrap: anywhere;
  font-size: 12px
}

.ph-connection small {
  overflow: hidden;
  max-width: 220px;
  color: var(--plugin-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap
}

.ph-alert, .ph-empty, .ph-loading {
  padding: 35px;
  border: 1px dashed var(--line);
  border-radius: 12px;
  text-align: center;
  background: var(--soft)
}

.ph-alert {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 16px;
  color: #b42318;
  text-align: left
}

.ph-alert span {
  flex: 1
}

.ph-alert button {
  border: 0;
  color: #b42318;
  background: transparent
}

.ph-empty div {
  font-size: 34px
}

.ph-empty h3 {
  margin: 9px 0 4px
}

.ph-empty p, .ph-loading p {
  margin: 0;
  color: var(--plugin-muted)
}

.ph-loading span {
  display: inline-block;
  width: 22px;
  height: 22px;
  border: 2px solid #ddd9ff;
  border-top-color: var(--plugin-primary);
  border-radius: 50%;
  animation: spin .8s linear infinite
}

@keyframes spin {
  to {
    transform: rotate(360deg)
  }
}

@media (max-width: 800px) {
  .ph-stats { grid-template-columns: repeat(2, 1fr); }
  .ph-stats div:nth-child(2) { border-right: 0; }
}
</style>
