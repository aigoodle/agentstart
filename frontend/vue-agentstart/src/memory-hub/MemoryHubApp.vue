<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { Brain, ChevronDown, ChevronLeft, ChevronRight, RefreshCw, Search, UserRound, UsersRound } from '@lucide/vue';
import { createAgentStartClient, type MemoryNamespace } from '../client';
import { useAgentStartClient } from '../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../config';
import { Button, InlineNotice, Input, Skeleton } from '../ui';
import { date, useInspection } from './inspection';
import MemoryRecords from './MemoryRecords.vue';

const props = defineProps<{ api?: MemoryNamespace }>();
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: config.apiBase, headers: () => mergeAgentStartHeaders(config.headers),
});
const api = computed(() => props.api ?? client.memory);
const input = ref('');
const keyword = ref('');
const ownerPage = ref(1);
const pageSize = 20;
const expanded = ref(false);
const selected = ref('');
const { data, error, busy, reload } = useInspection(signal => api.value.owners({
  page: ownerPage.value, pageSize, keyword: keyword.value,
}, { signal }));

const current = computed(() => data.value?.records.find(o => o.ownerId === selected.value) ?? data.value?.records[0]);
watch(input, (value, _, cleanup) => {
  const timer = setTimeout(() => {
    ownerPage.value = 1;
    keyword.value = value.trim();
  }, 250);
  cleanup(() => clearTimeout(timer));
});
watch(data, value => {
  if (!value) return;
  if (!value.records.length && ownerPage.value > 1) ownerPage.value = 1;
  selected.value = current.value?.ownerId ?? '';
});
function select(id: string) {
  selected.value = id;
  expanded.value = false;
}
defineExpose({ refresh: reload });
</script>

<template>
  <section class="memory-hub as-management">
    <div class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo" aria-hidden="true"><Brain /></div>
        <div class="as-page-header-text">
          <h1 class="as-page-title">记忆管理</h1>
          <div class="as-page-subtitle">按用户检索记忆，对照会话原文核查来源</div>
        </div>
      </div>
      <div class="as-page-header-controls">
        <Button :icon="RefreshCw" :loading="busy" @click="reload">刷新</Button>
      </div>
    </div>
    <div class="inventory">
      <aside class="owners" aria-label="用户列表" :class="{ expanded: expanded || !current }">
        <button class="owner-toggle" type="button" :aria-expanded="expanded || !current" @click="expanded = !expanded">
          <UsersRound :size="17" /><span>{{ current?.ownerId || '选择用户' }}</span> 切换用户 <ChevronDown :size="15" />
        </button>
        <div class="owner-panel">
          <div class="owner-title"><UsersRound :size="17" />用户列表 <span class="as-filter-count">{{ data?.total ?? '—' }}</span></div>
          <Input v-model:value="input" placeholder="搜索用户 ID" aria-label="搜索用户 ID" :maxlength="256" allow-clear>
            <template #prefix><Search :size="15" /></template>
          </Input>
          <div class="owner-list" :aria-busy="busy">
            <Skeleton v-if="busy" />
            <div v-else-if="!data?.records.length && !error" class="owner-empty">
              {{ keyword ? '未找到匹配的用户' : '暂无记忆或会话记录' }}
              <Button v-if="keyword" size="small" type="link" @click="input = ''">清除搜索</Button>
            </div>
            <button v-for="owner in data?.records" :key="owner.ownerId" type="button"
              class="owner-row" :aria-pressed="owner.ownerId === current?.ownerId" @click="select(owner.ownerId)">
              <span class="avatar"><UserRound :size="17" /></span>
              <span class="owner-label">
                <strong :title="owner.ownerId">{{ owner.ownerId }}</strong>
                <small><span>{{ owner.conversations }} 个会话</span><time :title="date(owner.updatedAt)">{{ date(owner.updatedAt).slice(0, 10) }}</time></small>
              </span>
            </button>
          </div>
          <div v-if="data && data.total > pageSize" class="owner-pages">
            <Button size="small" :icon="ChevronLeft" aria-label="上一页用户" :disabled="ownerPage === 1" @click="ownerPage--" />
            {{ ownerPage }} / {{ Math.ceil(data.total / pageSize) }}
            <Button size="small" :icon="ChevronRight" aria-label="下一页用户" :disabled="ownerPage * pageSize >= data.total" @click="ownerPage++" />
          </div>
        </div>
      </aside>
      <MemoryRecords v-if="current" :key="current.ownerId" :api="api" :owner-id="current.ownerId" />
      <div v-else class="inventory-empty">
        <InlineNotice v-if="error">{{ error }} <Button size="small" @click="reload">重试</Button></InlineNotice>
        <span v-else-if="busy" role="status">正在加载用户…</span>
        <template v-else><Brain :size="32" />{{ keyword ? '请更换用户 ID 或清除搜索' : '用户产生会话或记忆后，可在这里查看。' }}</template>
      </div>
    </div>
  </section>
</template>

<style scoped>
.memory-hub { container-type: inline-size; }
.inventory {
  display: grid;
  grid-template-columns: clamp(238px, 24%, 320px) minmax(0, 1fr);
  height: clamp(520px, calc(100dvh - 226px), 1200px);
  border: 1px solid var(--border);
  border-radius: calc(var(--radius) + 4px);
  overflow: hidden;
  background: var(--card);
}
.owners, .owner-panel, .owner-label { min-width: 0; min-height: 0; }
.owners { background: color-mix(in srgb, var(--muted) 48%, var(--card)); border-right: 1px solid var(--border); }
.owner-panel { display: flex; flex-direction: column; height: 100%; padding: 20px 15px 0; gap: 16px; }
.owner-title, .owner-row, .owner-toggle, .owner-pages { display: flex; align-items: center; gap: 10px; }
.owner-title { font-size: 15px; font-weight: 600; min-height: 28px; }
.owner-title svg, .owner-title span, .owner-label small, .owner-empty, .inventory-empty, .owner-pages { color: var(--muted-foreground); }
.owner-toggle { display: none; }
.owner-list { min-height: 0; flex: 1; margin-inline: -9px; padding: 0 5px 12px; overflow: auto; scrollbar-width: thin; }
.owner-row, .owner-toggle { width: 100%; cursor: pointer; border: 0; text-align: left; background: transparent; font: inherit; color: inherit; }
.owner-row { border-radius: var(--radius); padding: 12px 10px; margin-bottom: 4px; }
.owner-row:hover { background: var(--accent); }
.owner-row[aria-pressed='true'] { background: var(--as-selection-bg); color: var(--as-highlight); }
.owner-row:focus-visible, .owner-toggle:focus-visible { outline: 2px solid var(--ring); outline-offset: -2px; }
.avatar { display: grid; place-items: center; flex: none; width: 32px; height: 32px; border-radius: 50%; background: var(--secondary); color: var(--muted-foreground); }
[aria-pressed='true'] .avatar { background: var(--primary); color: var(--primary-foreground); }
.owner-label { flex: 1; }
.owner-label strong, .owner-toggle span { overflow: hidden; display: block; white-space: nowrap; text-overflow: ellipsis; font-weight: 600; font-size: 14px; }
.owner-label small { font-size: 12px; display: flex; justify-content: space-between; gap: 4px; margin-top: 5px; }
.owner-pages { justify-content: space-between; padding-block: 12px; font-size: 12px; border-top: 1px solid var(--border); }
.owner-empty, .inventory-empty { display: grid; place-content: center; justify-items: center; gap: 14px; padding: 22px 8px; font-size: 13px; }
@container (max-width: 790px) {
  .inventory { display: flex; flex-direction: column; height: auto; min-height: 440px; }
  .owners { border: 0; border-bottom: 1px solid var(--border); }
  .owner-toggle { display: flex; padding: 14px 16px; font-size: 13px; color: var(--as-highlight); }
  .owner-toggle span { flex: 1; color: var(--foreground); }
  .owner-toggle svg { flex: none; }
  .owner-title, .owners:not(.expanded) .owner-panel { display: none; }
  .owner-panel { height: auto; padding-top: 0; }
  .owner-list { max-height: 245px; flex: auto; }
  .inventory-empty { min-height: 180px; text-align: center; }
}
</style>
