<script setup lang="ts">
import { ref } from 'vue';
import type { MemoryEntry, MemoryNamespace, MemoryTier } from '../client/memory';
import { Button, Drawer, InlineNotice, Pagination, Skeleton, Tag } from '../ui';
import { date, issues, kind, useInspection, views } from './inspection';
import MemoryText from './MemoryText.vue';

const props = defineProps<{ api: MemoryNamespace; item: MemoryEntry; ownerId: string; keyword: string }>();
defineEmits<{ close: [] }>();
const page = ref(1);
const size = ref(10);
const tiers: MemoryTier[] = ['CONVERSATION', 'SHORT_TERM', 'LONG_TERM'];
const view = ref<MemoryTier>('CONVERSATION');
const { data, busy, error, reload } = useInspection(async signal => {
  const { conversationId, appId } = props.item;
  if (!conversationId) return;
  return props.api.search({
    ownerId: props.ownerId, conversationId, appId: appId ?? '',
    view: view.value, page: page.value, pageSize: size.value,
  }, { signal });
});
</script>

<template>
  <Drawer open width="min(620px, 100vw)" :title="item.tier === 'CONVERSATION' ? '会话详情' : '记忆详情'" @close="$emit('close')">
    <div class="memory-detail">
      <div class="summary"><Tag :color="item.tier === 'LONG_TERM' ? 'green' : 'blue'">{{ views[item.tier] }}</Tag>{{ kind(item) }}</div>
      <MemoryText :content="item.content" :keyword="keyword" />
      <InlineNotice v-if="item.issue" type="warning">待核对 · {{ issues[item.issue] }}</InlineNotice>
      <dl>
        <dt>用户 ID</dt><dd>{{ ownerId }}</dd>
        <dt>来源应用</dt><dd>{{ item.appId || '未记录' }}</dd>
        <template v-if="item.notebook">
          <dt>工作区文档</dt><dd>AgentScope / {{ item.notebook }}</dd>
        </template>
        <template v-else>
          <dt>来源会话</dt><dd>{{ item.conversationId || '未记录' }}</dd>
          <dt>记录 ID</dt><dd>{{ item.id }}</dd>
        </template>
        <template v-if="item.factKey"><dt>事实键</dt><dd>{{ item.factKey }}</dd></template>
        <template v-if="item.createdAt"><dt>创建时间</dt><dd>{{ date(item.createdAt) }}</dd></template>
        <dt>更新时间</dt><dd>{{ date(item.updatedAt) }}</dd>
        <template v-if="item.tier !== 'CONVERSATION' && !item.notebook">
          <dt>到期时间</dt><dd>{{ item.expiresAt ? date(item.expiresAt) : item.tier === 'LONG_TERM' ? '无期限' : '未记录' }}</dd>
          <dt>重要度</dt><dd>{{ item.importance?.toFixed(2) ?? '—' }}</dd>
          <dt>召回次数</dt><dd>{{ item.accessCount ?? '—' }}</dd>
          <dt>最近召回</dt><dd>{{ date(item.lastAccessedAt) }}</dd>
        </template>
      </dl>
      <p v-if="item.notebook">工作区文档可能合并了多轮对话，无法定位到单条会话原文。</p>
      <template v-else-if="item.conversationId">
        <h3>核对此会话 <small>仅统计关联到此会话的记录</small></h3>
        <div class="as-filter-tabs" role="group" aria-label="核对此会话">
          <Button v-for="tier in tiers" :key="tier" type="text" :aria-pressed="view === tier" @click="view = tier; page = 1">
            {{ views[tier] }} <span class="as-filter-count">{{ data?.counts[tier] ?? '–' }}</span>
          </Button>
        </div>
        <Skeleton v-if="busy" />
        <InlineNotice v-else-if="error">{{ error }} <Button size="small" @click="reload">重试</Button></InlineNotice>
        <p v-else-if="!data?.records.length">未找到关联的{{ views[view] }}。{{ view === 'LONG_TERM' ? '跨会话工作区笔记可在用户的长期记忆中查看。' : '' }}</p>
        <template v-else>
          <article v-for="message in data.records" :key="message.id"
            :class="{ matched: message.id === item.id || (message.role === item.role && message.content === item.content) }">
            <header><strong>{{ kind(message) }}</strong><time>{{ date(message.createdAt) }}</time></header>
            <MemoryText :content="message.content" :keyword="keyword" />
          </article>
          <Pagination v-if="data.total > 10" :total="data.total" :page="page" :page-size="size"
            @page-change="page = $event" @page-size-change="size = $event; page = 1" />
        </template>
      </template>
    </div>
  </Drawer>
</template>

<style scoped>
.memory-detail { display: grid; gap: 16px; grid-template-columns: minmax(0, 1fr); font-size: 14px; font-family: var(--as-font-family); }
.summary, .memory-detail header, .memory-detail h3 { display: flex; align-items: center; gap: 10px; font-weight: 600; }
.memory-detail dl { display: grid; grid-template-columns: 78px minmax(0, 1fr); gap: 10px; margin: 0; padding: 18px 0; border-block: 1px solid var(--border); font-size: 13px; }
.memory-detail dd { margin: 0; overflow-wrap: anywhere; }
.memory-detail dt, .memory-detail time, .memory-detail small, .memory-detail p { color: var(--muted-foreground); font-weight: 400; }
.memory-detail h3 { margin: 0; font-size: 15px; }
.memory-detail .as-filter-tabs { gap: clamp(8px, 2vw, 20px); margin-top: -10px; border-bottom: 1px solid var(--border); }
.memory-detail .as-filter-tabs > button { font-size: 13px; gap: 4px; cursor: pointer; }
.memory-detail p { margin: 0; font-size: 13px; }
.memory-detail article { padding-inline: 12px; border-left: 2px solid var(--border); }
.memory-detail article.matched { border-color: var(--as-highlight); }
.memory-detail header { font-size: 13px; margin-bottom: 6px; }
.memory-detail time, .memory-detail small { font-size: 12px; }
</style>
