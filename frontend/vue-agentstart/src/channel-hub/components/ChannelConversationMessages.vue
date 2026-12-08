<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { useResizeObserver } from '@vueuse/core';
import type { AgentStartClient } from '../../client';
import type { ChannelConnection, ChannelConversation, ChannelEvent } from '../types';
import { chatEntries } from '../channel-chat';
import ChannelChatMessage from './ChannelChatMessage.vue';
import { Button } from '../../ui/shadcn/button';

const props = defineProps<{
  conversation: Pick<ChannelConversation, 'id' | 'provider' | 'channelId' | 'connectionId' | 'conversationId' | 'lastEventId'>;
  connections: ChannelConnection[];
  client: AgentStartClient;
  refreshKey: number;
  referenceEvents: ChannelEvent[];
}>();
const emit = defineEmits<{ reply: [event: ChannelEvent]; handoff: [event: ChannelEvent]; retry: [event: ChannelEvent] }>();
const events = ref<ChannelEvent[]>([]);
const references = ref<ChannelEvent[]>([]);
const nextCursor = ref<string>();
const hasMore = ref(false);
const total = ref(0);
const loading = ref(false);
const error = ref('');
const viewport = ref<HTMLElement>();
const feed = ref<HTMLElement>();
const panelHeight = ref(220);
const nearBottom = ref(true);
const initialized = ref(false);
const showContext = ref(false);
// Keep the message the user opened stable while the queue receives newer messages.
const focusedEventId = ref(props.conversation.lastEventId);
let generation = 0;
let fetching = false;
let loadingHistory = false;
const entries = computed(() => {
  const focused = props.referenceEvents.find(event => event.id === focusedEventId.value
    && event.connectionId === props.conversation.connectionId && event.conversationId === props.conversation.conversationId);
  const items = focused && !events.value.some(event => event.id === focused.id) ? [...events.value, focused] : events.value;
  return chatEntries(items, [...props.referenceEvents, ...items, ...references.value]);
});
const currentEntry = computed(() => entries.value.find(entry => entry.event.id === focusedEventId.value) || entries.value.at(-1));
const visibleEntries = computed(() => showContext.value ? entries.value : currentEntry.value ? [currentEntry.value] : []);
const merge = (a: ChannelEvent[], b: ChannelEvent[]) => [...new Map([...a, ...b].map(event => [event.id, event])).values()];

function anchor() {
  const el = viewport.value;
  if (!el) return undefined;
  const node = [...el.querySelectorAll<HTMLElement>('.cmd-msg')].find(node => node.getBoundingClientRect().bottom > el.getBoundingClientRect().top);
  return node ? { id: node.dataset.eventId, top: node.getBoundingClientRect().top } : undefined;
}
function restore(saved: ReturnType<typeof anchor>) {
  if (!saved || !viewport.value) return;
  const node = [...viewport.value.querySelectorAll<HTMLElement>('.cmd-msg')].find(node => node.dataset.eventId === saved.id);
  if (node) viewport.value.scrollTop += node.getBoundingClientRect().top - saved.top;
}
function bottom() { if (viewport.value) viewport.value.scrollTop = viewport.value.scrollHeight; }

async function fetchPage(cursor?: string) {
  const api = props.client.channels;
  const row = props.conversation;
  if (!row.connectionId || !row.conversationId) return {
    items: props.referenceEvents.filter(event => event.id === focusedEventId.value), references: [], hasMore: false, nextCursor: undefined, total: 1,
  };
  if (typeof api.timelineChannelEvents === 'function') return api.timelineChannelEvents({
    provider: row.provider, channelId: row.channelId, connectionId: row.connectionId,
    conversationId: row.conversationId, cursor, limit: 20,
  });
  if (typeof api.pageChannelEvents === 'function') {
    const page = await api.pageChannelEvents({ connectionId: row.connectionId, conversationId: row.conversationId, cursor, limit: 50 });
    return { ...page, references: [], total: undefined };
  }
  const items = props.referenceEvents.filter(event => event.connectionId === row.connectionId && event.conversationId === row.conversationId);
  return { items, references: [], nextCursor: undefined, hasMore: false, total: items.length };
}

async function load(older = false) {
  if (fetching || (older && !hasMore.value)) return;
  const request = ++generation;
  const existing = events.value;
  const saved = !nearBottom.value || older ? anchor() : undefined;
  fetching = true;
  loadingHistory = older;
  loading.value = !initialized.value || older;
  error.value = '';
  try {
    let page = await fetchPage(older ? nextCursor.value : undefined);
    if (request !== generation) return;
    let incoming = page.items;
    let sources = page.references;
    const known = new Set(existing.map(event => event.id));
    const visited = new Set<string>();
    while (!older && page.hasMore && page.nextCursor && !visited.has(page.nextCursor) && ((known.size && !incoming.some(event => known.has(event.id)))
      || (showContext.value && focusedEventId.value && !existing.some(event => event.id === focusedEventId.value) && !incoming.some(event => event.id === focusedEventId.value)))) {
      visited.add(page.nextCursor);
      page = await fetchPage(page.nextCursor);
      if (request !== generation) return;
      incoming = merge(incoming, page.items);
      sources = merge(sources, page.references);
    }
    events.value = merge(existing, incoming);
    if (!focusedEventId.value) focusedEventId.value = currentEntry.value?.event.id;
    references.value = merge(references.value, sources);
    total.value = page.total ?? events.value.length;
    if (older || !initialized.value) { nextCursor.value = page.nextCursor; hasMore.value = page.hasMore; }
    loading.value = false;
    await nextTick();
    if (request !== generation) return;
    if (!initialized.value) {
      // Freeze the expanded panel's height after its first render. Polling only changes its contents.
      panelHeight.value = Math.max(180, Math.min(420, (feed.value?.scrollHeight ?? 0) + 28));
      initialized.value = true;
      await nextTick();
      if (showContext.value) bottom();
      else if (viewport.value) {
        viewport.value.scrollTop = 0;
        nearBottom.value = viewport.value.scrollHeight - viewport.value.clientHeight < 60;
      }
    } else if (saved) restore(saved);
    else if (nearBottom.value) bottom();
  } catch (failure: any) {
    if (request === generation) error.value = failure?.message || '消息加载失败';
  } finally {
    if (request === generation) { fetching = false; loadingHistory = false; loading.value = false; }
  }
}
async function toggleContext() {
  showContext.value = !showContext.value;
  if (showContext.value && !events.value.some(event => event.id === focusedEventId.value)) await load();
  await nextTick();
  const el = viewport.value;
  const node = el && [...el.querySelectorAll<HTMLElement>('.cmd-msg')].find(node => node.dataset.eventId === focusedEventId.value);
  if (el && node) el.scrollTop += node.getBoundingClientRect().top - el.getBoundingClientRect().top - 16;
  if (el) nearBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 60;
}
function onScroll() {
  const el = viewport.value;
  if (!el) return;
  nearBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 60;
  if (showContext.value && el.scrollTop < 24 && !nearBottom.value) void load(true);
}
function onWheel(event: WheelEvent) { if (showContext.value && event.deltaY < 0 && (viewport.value?.scrollTop ?? 0) < 24) void load(true); }
function onMediaLoad() { if (nearBottom.value && !loadingHistory) bottom(); }
function status(event: ChannelEvent) {
  if (event.direction === 'INTERNAL') return '仅内部可见';
  if (event.direction === 'INBOUND') return event.errorMessage ? '处理失败' : event.handled ? '已处理' : '已接收';
  return ({ PENDING: '等待发送', SENDING: '正在发送', SENT: '已发送', DELIVERED: '已送达', FAILED: '发送失败', AGENT_REPLIED: '机器人已回复' } as Record<string, string>)[event.status] || event.status;
}
watch(() => props.refreshKey, () => { void load(); }, { immediate: true });
useResizeObserver(viewport, () => { if (nearBottom.value && !loadingHistory) bottom(); });
onBeforeUnmount(() => { generation++; });
</script>

<template>
  <section class="cmd-inline-messages" aria-label="会话内聊天记录">
    <header class="cmd-inline-heading">
      <span>{{ showContext ? '上下文消息' : '当前消息' }}</span>
      <div class="cmd-inline-heading-actions">
        <small v-if="showContext">已加载 {{ events.length }} / {{ total }} 条</small>
        <Button v-if="conversation.connectionId && conversation.conversationId" variant="ghost" size="xs" class="cmd-context-toggle" :aria-pressed="showContext" @click="toggleContext">{{ showContext ? '只看当前消息' : '查看上下文' }}</Button>
      </div>
    </header>
    <div ref="viewport" class="cmd-inline-chat" :style="{ height: `${showContext ? 420 : panelHeight}px` }" tabindex="0" aria-label="滚动查看会话消息" @scroll.passive="onScroll" @wheel.passive="onWheel" @load.capture="onMediaLoad">
      <div ref="feed" class="cmd-inline-feed">
        <Button v-if="showContext && hasMore" variant="ghost" class="cmd-inline-history" :disabled="loading" @click="load(true)">{{ loading ? '加载中…' : '加载更早消息' }}</Button>
        <small v-else-if="showContext && initialized" class="cmd-inline-history">已显示全部历史消息</small>
        <p v-if="loading && !visibleEntries.length" class="cmd-inline-empty">正在加载消息…</p>
        <p v-if="error" class="cmd-inline-error" role="alert">{{ error }} <Button variant="ghost" @click="load()">重试</Button></p>
        <p v-if="!loading && !error && !visibleEntries.length" class="cmd-inline-empty">暂无消息</p>
        <ChannelChatMessage v-for="entry in visibleEntries" :key="entry.event.id" :class="{ 'cmd-current-message': showContext && entry.event.id === focusedEventId }" :aria-current="showContext && entry.event.id === focusedEventId ? 'true' : undefined" :event="entry.event" :source="entry.source" :connections="connections" :status="status(entry.event)">
          <template v-if="entry.event.direction === 'INBOUND'" #actions>
            <Button v-if="entry.event.status === 'ERROR'" variant="ghost" class="cmd-inline-op" @click="emit('retry', entry.event)">重试并回送</Button>
            <Button v-if="entry.event.senderId" variant="ghost" class="cmd-inline-op" @click="emit('reply', entry.event)">回复</Button>
            <Button v-if="entry.event.status !== 'HANDOFF'" variant="ghost" class="cmd-inline-op" @click="emit('handoff', entry.event)">转人工</Button>
          </template>
        </ChannelChatMessage>
      </div>
    </div>
  </section>
</template>

<style scoped>
.cmd-inline-messages { min-width: 0; margin-top: 10px; border: 1px solid var(--as-border); border-radius: 8px; overflow: hidden; }
.cmd-inline-heading { display: flex; align-items: center; justify-content: space-between; padding: 8px 12px; color: var(--as-text-secondary); background: var(--as-bg); font-size: 12px; }
.cmd-inline-heading small { font-size: 11px; }
.cmd-inline-heading-actions { display: flex; align-items: center; flex-wrap: wrap; justify-content: flex-end; gap: 6px; }
.cmd-context-toggle { height: 26px; padding: 0 8px; color: var(--as-primary); font-size: 11px; }
.cmd-current-message { border-radius: 6px; outline: 1px solid color-mix(in srgb, var(--as-primary) 45%, transparent); outline-offset: 5px; }
.cmd-inline-chat {
  --chat-inbound: var(--as-bg, #0b2439);
  --chat-outbound: color-mix(in srgb, var(--as-success, #21a675) 22%, var(--as-bg));
  --chat-text: var(--as-text);
  --chat-outbound-text: var(--as-text);
  --chat-bubble-border: color-mix(in srgb, var(--as-primary) 24%, var(--as-border));
  --chat-outbound-border: color-mix(in srgb, var(--as-success) 45%, var(--as-border));
  --chat-note: color-mix(in srgb, var(--as-warning) 12%, var(--as-bg));
  max-height: min(420px, 55vh); min-height: 160px; overflow-y: auto; overflow-x: hidden;
  scrollbar-gutter: stable; overflow-anchor: none; overscroll-behavior: contain;
  background: var(--as-bg-layout); font-family: var(--as-font-family);
}
.cmd-inline-feed { display: grid; gap: 18px; align-content: start; padding: 14px; min-width: 0; }
.cmd-inline-history { justify-self: center; color: var(--as-text-secondary); font-size: 11px; height: auto; padding: 0; }
.cmd-inline-empty { margin: 20px 0; color: var(--as-text-secondary); text-align: center; font-size: 12px; }
.cmd-inline-error { color: var(--as-danger); font-size: 12px; overflow-wrap: anywhere; }
.cmd-inline-op { padding: 0; height: auto; min-height: 0; line-height: 1.5; color: var(--as-primary); font-size: 11px; }
@media (max-width: 480px) { .cmd-inline-feed { padding: 12px 9px; gap: 16px; } }
</style>
