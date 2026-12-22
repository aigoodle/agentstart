<script setup lang="ts">
import { ref, watch } from 'vue';
import { Archive, ChevronRight, Clock3, FileText, Layers, MessagesSquare, Search, SearchX } from '@lucide/vue';
import type { MemoryEntry, MemoryNamespace, MemoryView } from '../client/memory';
import { Button, InlineNotice, Input, Pagination, Skeleton, Tag } from '../ui';
import { date, issues, kind, useInspection, views } from './inspection';
import MemoryText from './MemoryText.vue';
import MemoryDetails from './MemoryDetails.vue';

const props = defineProps<{ api: MemoryNamespace; ownerId: string }>();
const view = ref<MemoryView>('ALL');
const draft = ref('');
const keyword = ref('');
const page = ref(1);
const size = ref(10);
const list = ref<HTMLElement>();
const selected = ref<MemoryEntry>();
const { data, busy, error, reload } = useInspection(signal => props.api.search({
  ownerId: props.ownerId, view: view.value, keyword: keyword.value, page: page.value, pageSize: size.value,
}, { signal }));

watch(data, value => {
  if (list.value) list.value.scrollTop = 0;
  if (value && !value.records.length && page.value > 1) page.value = 1;
});
watch(draft, value => { if (!value && keyword.value) submit(); });
function submit() {
  page.value = 1;
  if (keyword.value === draft.value.trim()) reload();
  keyword.value = draft.value.trim();
}
function changeView(next: MemoryView) {
  page.value = 1;
  view.value = next;
}
function expiresSoon(expires: string) {
  return Date.parse(expires) - Date.now() <= 86400000;
}
</script>

<template>
  <section class="records" aria-label="用户记忆">
    <div class="records-header">
      <h2 :title="ownerId">{{ ownerId }}</h2>
      <form class="query" role="search" @submit.prevent="submit">
        <Input v-model:value="draft" aria-label="检索记忆" placeholder="搜索内容、应用或会话 ID" allow-clear :maxlength="256">
          <template #prefix><Search :size="16" /></template>
        </Input>
        <Button type="primary" html-type="submit">检索</Button>
      </form>
    </div>
    <div class="as-management-toolbar">
      <div class="as-filter-tabs" role="group" aria-label="记忆类型">
        <Button v-for="(label, key) in views" :key="key" type="text"
          :aria-pressed="view === key" :data-view="key" @click="changeView(key)">
          {{ label }} <span class="as-filter-count">{{ data?.counts[key] ?? '–' }}</span>
        </Button>
      </div>
    </div>
    <div ref="list" class="record-list" :aria-busy="busy">
      <div v-if="busy" class="loading"><Skeleton /><Skeleton /></div>
      <InlineNotice v-else-if="error">{{ error }} <Button size="small" @click="reload">重试</Button></InlineNotice>
      <template v-else-if="data">
        <InlineNotice v-if="data.workspaceIncomplete" type="warning">部分智能体笔记无法读取或超出读取上限，以下计数仅含已读取的记录。</InlineNotice>
        <p v-if="view === 'REVIEW'" class="note">检查内容、来源和到期时间。短期记忆还会核对原文中的角色与内容。独立的智能体笔记不参与检查。</p>
        <p v-else-if="view === 'LONG_TERM'" class="note">包含平台提取的事实和智能体工作区记忆。笔记与每日记录按文档计数。</p>
        <p v-else-if="view === 'CONVERSATION'" class="note">原文按最新消息在前显示。关闭个人记忆时也可能保留会话原文。</p>
        <div v-if="!data.records.length" class="record-empty" role="status">
          <SearchX v-if="keyword" :size="30" /><Layers v-else :size="30" />
          <template v-if="keyword">
            当前分类没有匹配的记录
            <Button size="small" @click="draft = ''">清除检索词</Button>
          </template>
          <template v-else-if="view === 'REVIEW'">未发现需要核对的记录</template>
          <template v-else>
            暂无{{ view === 'ALL' ? '有效记忆' : views[view] }}
            <span v-if="view === 'SHORT_TERM'">短期记忆到期后会自动清理。</span>
            <Button v-if="data.counts.CONVERSATION" size="small" @click="changeView('CONVERSATION')">查看会话原文</Button>
          </template>
        </div>
        <button v-for="item in data.records" :key="item.id" type="button" class="memory-entry" @click="selected = item">
          <span class="marker" :data-tier="item.tier">
            <FileText v-if="item.notebook" /><Archive v-else-if="item.tier === 'LONG_TERM'" />
            <Clock3 v-else-if="item.tier === 'SHORT_TERM'" /><MessagesSquare v-else />
          </span>
          <div class="entry-body">
            <div class="meta">
              <strong>{{ views[item.tier] }}</strong><span>{{ kind(item) }}</span>
              <Tag v-if="item.issue" color="warning">{{ issues[item.issue] }}</Tag>
              <Tag v-if="item.expiresAt && expiresSoon(item.expiresAt)" color="orange">24 小时内到期</Tag>
              <time>{{ date(item.updatedAt) }}</time>
            </div>
            <MemoryText :content="item.content" :keyword="keyword" preview />
            <div class="origin">
              <span v-if="item.appId" :title="item.appId">应用 {{ item.appId }}</span>
              <span v-if="item.notebook">AgentScope / {{ item.notebook }}</span>
              <span v-else-if="item.conversationId" :title="item.conversationId">会话 {{ item.conversationId }}</span>
              <span v-if="item.expiresAt" class="metric">{{ date(item.expiresAt) }} 到期</span>
              <span v-else-if="item.tier === 'LONG_TERM' && item.accessCount != null" class="metric">已召回 {{ item.accessCount }} 次</span>
            </div>
          </div>
          <ChevronRight class="chevron" :size="16" />
        </button>
      </template>
    </div>
    <Pagination v-if="data && data.total > 10" :total="data.total" :page="page" :page-size="size"
      @page-change="page = $event" @page-size-change="size = $event; page = 1" />
    <MemoryDetails v-if="selected" :item="selected" :owner-id="ownerId" :api="api" :keyword="keyword" @close="selected = undefined" />
  </section>
</template>

<style scoped>
.records { min-width: 0; min-height: 0; display: flex; flex-direction: column; padding: 0 24px; }
.records-header, .query, .meta, .origin { display: flex; align-items: center; gap: 10px; }
.records-header { padding: 18px 0 10px; justify-content: space-between; }
.records-header h2 { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 18px; font-weight: 600; margin: 0; }
.query { width: min(62%, 450px); flex: none; }
.query > :first-child { min-width: 0; flex: 1; font-size: 13px; }
.as-management-toolbar { margin: 0; }
.as-filter-tabs { width: 100%; gap: clamp(14px, 2cqw, 30px); }
.as-filter-tabs > button { cursor: pointer; }
.as-filter-tabs [data-view='REVIEW'] { margin-left: auto; }
.record-list { flex: 1; min-height: 0; overflow: auto; scrollbar-width: thin; margin-inline: -8px; padding-inline: 8px; }
.loading { padding-top: 32px; display: grid; gap: 40px; }
.record-list > .as-inline-notice { margin-top: 16px; }
.note { font-size: 13px; color: var(--muted-foreground); margin: 14px 0 0; line-height: 1.6; }
.record-empty { display: grid; justify-items: center; align-content: center; min-height: 260px; height: 85%; gap: 12px; font-size: 14px; color: var(--muted-foreground); }
.record-empty span { font-size: 13px; }
.memory-entry {
  display: flex; align-items: flex-start; gap: 14px; position: relative; width: 100%; padding: 19px 4px;
  border: 0; background: transparent; font: inherit; color: inherit; text-align: left; cursor: pointer;
}
.memory-entry + .memory-entry .entry-body::before {
  position: absolute; content: ''; top: 0; right: 0; left: 50px; height: 1px; background: var(--border);
}
.memory-entry:hover { background: color-mix(in srgb, var(--accent) 56%, transparent); }
.memory-entry:focus-visible { outline: 2px solid var(--ring); outline-offset: -2px; }
.marker { position: relative; display: grid; place-items: center; width: 32px; height: 32px; flex: none; border-radius: 50%; color: var(--muted-foreground); background: var(--secondary); }
.marker[data-tier="SHORT_TERM"] { background: var(--as-selection-bg); color: var(--as-highlight); }
.marker[data-tier="LONG_TERM"] { color: color-mix(in srgb, var(--as-success) 60%, var(--foreground)); background: color-mix(in srgb, var(--as-success) 12%, var(--card)); }
.marker svg { width: 17px; height: 17px; }
.memory-entry:not(:last-child)::before { position: absolute; content: ''; width: 1px; top: 55px; bottom: -15px; left: 20px; background: var(--border); }
.entry-body { display: grid; gap: 7px; flex: 1; min-width: 0; }
.meta, .origin, .chevron { font-size: 12px; color: var(--muted-foreground); }
.meta { flex-wrap: wrap; row-gap: 6px; min-height: 23px; }
.meta strong { font-size: 14px; color: var(--foreground); font-weight: 600; }
.meta time, .metric { margin-left: auto; font-variant-numeric: tabular-nums; white-space: nowrap; }
.origin { gap: 16px; }
.origin > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.origin .metric { flex: none; }
.chevron { align-self: center; flex: none; }
.memory-entry:hover .chevron { color: var(--as-highlight); }
.as-pagination { border-top: 1px solid var(--border); }
@container (max-width: 440px) {
  .as-pagination { justify-content: center; }
  .as-pagination :deep(.as-pagination-total) { flex-basis: calc(100% - 128px); }
}
@container (max-width: 790px) {
  .records { padding: 0 16px; }
  .records-header h2 { display: none; }
  .query { width: 100%; }
  .record-list { overflow: visible; }
  .as-filter-tabs { flex-wrap: wrap; gap: 0 14px; }
  .as-filter-tabs > button { height: 38px; font-size: 13px; }
  .as-filter-tabs [data-view='REVIEW'] { margin-left: 0; }
}
@container (max-width: 530px) {
  .memory-entry { padding: 16px 0; gap: 6px; }
  .memory-entry + .memory-entry .entry-body::before { left: 0; }
  .marker, .memory-entry::before { display: none; }
  .origin { flex-wrap: wrap; gap: 4px 14px; }
  .origin > span { max-width: 100%; }
  .origin .metric { margin-left: 0; }
  .meta time { margin-left: 0; }
}
</style>
