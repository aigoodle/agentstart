<script setup lang="ts">
import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';
import { computed, ref, useId, watch } from 'vue';
import type { ChannelConnection, ChannelEvent } from '../types';
import { avatarInitial, messageName, messagePreview, formatChannelTime, messageKind, messageTimestamp } from '../channel-chat';

const props = defineProps<{
  event: ChannelEvent;
  source?: ChannelEvent;
  connections: ChannelConnection[];
  status: string;
}>();
const messageDomId = useId();
const name = computed(() => messageName(props.event, props.connections));
const outbound = computed(() => props.event.direction === 'OUTBOUND');
const internal = computed(() => props.event.direction === 'INTERNAL');
const failedAvatar = ref(false);
const avatarUrl = computed(() => {
  const value = props.event.contentPayload?.senderAvatarUrl || props.event.contentPayload?.avatarUrl;
  return typeof value === 'string' && /^(https?:\/\/|\/)/.test(value) ? value : '';
});
watch(avatarUrl, () => { failedAvatar.value = false; });
const role = computed(() => internal.value ? '仅内部可见' : !outbound.value ? ''
  : props.event.senderType === 'AGENT' ? '机器人' : props.event.senderType === 'ADMIN' ? '管理员' : '员工');
const timestamp = computed(() => messageTimestamp(props.event));
const time = computed(() => formatChannelTime(timestamp.value));
const failed = computed(() => ['FAILED', 'ERROR'].includes(props.event.status) || !!props.event.errorMessage);
</script>

<template>
  <article :id="`channel-message-${messageDomId}`" class="cmd-msg" :class="{
    'is-outbound': outbound, 'is-inbound': !outbound && !internal, 'is-internal': internal,
  }" :data-event-id="event.id" :aria-label="`${name}的${internal ? '内部备注' : '消息'}`">
    <div class="cmd-avatar" :class="{ 'is-agent': event.senderType === 'AGENT' }" :aria-label="`${name}的头像`">
      <img v-if="avatarUrl && !failedAvatar" :src="avatarUrl" alt="" loading="lazy" @error="failedAvatar = true" />
      <span v-else>{{ avatarInitial(name) }}</span>
    </div>
    <div class="cmd-message-body">
      <header class="cmd-message-author">
        <span class="cmd-sender" :title="name">{{ name }}</span>
        <span class="cmd-direction">{{ messageKind(event) }}</span>
        <span v-if="role" class="cmd-role">{{ role }}</span>
        <time v-if="time" :datetime="timestamp" :title="`${outbound ? '发送' : '接收'}时间 ${time}`">{{ time }}</time>
      </header>
      <div class="cmd-bubble" :class="internal ? 'is-internal' : outbound ? 'is-outbound' : 'is-inbound'">
        <p v-if="event.content?.trim()">{{ event.content.trim() }}</p>
        <p v-else-if="!event.attachments?.length" class="cmd-no-text">[非文本消息]</p>
        <div v-if="event.attachments?.length" class="cmd-attachments">
          <template v-for="(attachment, index) in event.attachments" :key="index">
            <img v-if="attachment.type === 'IMAGE' && attachment.url" :src="attachment.url" :alt="attachment.name || '图片'" loading="lazy" />
            <audio v-else-if="attachment.type === 'AUDIO' && attachment.url" :src="attachment.url" controls preload="none" />
            <video v-else-if="attachment.type === 'VIDEO' && attachment.url" :src="attachment.url" controls preload="metadata" />
            <a v-else-if="attachment.url" :href="attachment.url" target="_blank" rel="noopener noreferrer">{{ attachment.name || '查看附件' }}</a>
            <span v-else>{{ attachment.name || attachment.type }}</span>
          </template>
        </div>
        <blockquote v-if="event.replyToEventId" class="cmd-reply-ref" :title="messagePreview(source)">
          <span>{{ source ? messageName(source, connections) : '引用消息' }}</span>
          <p>{{ messagePreview(source) }}</p>
        </blockquote>
      </div>
      <footer class="cmd-message-footer">
        <span class="cmd-message-status" :class="{ 'is-failed': failed }" :title="event.errorMessage || status">
          <span v-if="outbound && !failed" aria-hidden="true">{{ event.status === 'DELIVERED' ? '✓✓' : event.status === 'SENT' ? '✓' : '·' }}</span>
          {{ status }}
        </span>
        <div v-if="$slots.actions" class="cmd-message-actions"><slot name="actions" /></div>
        <CollapsibleSection v-if="event.platformMessageId || event.durationMs != null || event.errorMessage" class="cmd-message-details">
          <template #trigger>详情</template>
          <dl>
            <template v-if="event.platformMessageId"><dt>平台消息</dt><dd>{{ event.platformMessageId }}</dd></template>
            <template v-if="event.durationMs != null"><dt>处理耗时</dt><dd>{{ event.durationMs }} ms</dd></template>
            <template v-if="event.errorMessage"><dt>错误信息</dt><dd>{{ event.errorMessage }}</dd></template>
          </dl>
        </CollapsibleSection>
      </footer>
      <p v-if="event.errorMessage" class="cmd-message-error" role="alert">{{ event.errorMessage }}</p>
    </div>
  </article>
</template>

<style scoped>
.cmd-msg { display: flex; align-items: flex-start; gap: 10px; min-width: 0; scroll-margin-block: 20px; }
.cmd-msg.is-outbound { flex-direction: row-reverse; }
.cmd-avatar { width: 38px; height: 38px; flex: 0 0 38px; display: grid; place-items: center; overflow: hidden; border-radius: 7px; background: #dde8ef; color: #395975; font-size: 17px; font-weight: 600; user-select: none; }
.cmd-avatar img { width: 100%; height: 100%; object-fit: cover; }
.is-outbound > .cmd-avatar { background: #d6e8cb; color: #376447; }
.cmd-avatar.is-agent { background: #dde1f3; color: #556395; }
.cmd-message-body { display: flex; flex-direction: column; align-items: flex-start; min-width: 0; max-width: min(78%, 540px); }
.is-outbound > .cmd-message-body { align-items: flex-end; }
.cmd-message-author { display: flex; align-items: baseline; flex-wrap: wrap; gap: 7px; max-width: 100%; margin: 0 0 6px; color: var(--as-text-secondary, #6b7280); font-size: 11px; line-height: 1.4; }
.is-outbound .cmd-message-author { justify-content: flex-end; }
.cmd-sender { max-width: 100%; font-size: 12px; overflow-wrap: anywhere; }
.cmd-role { opacity: .8; }
.cmd-direction { font-size: 10px; padding: 1px 5px; border-radius: 3px; background: color-mix(in srgb, var(--as-primary) 8%, transparent); }
.is-outbound .cmd-direction { background: color-mix(in srgb, #67a741 16%, transparent); }
.cmd-message-author time { flex-basis: 100%; white-space: nowrap; font-variant-numeric: tabular-nums; opacity: .9; }
.cmd-bubble { position: relative; max-width: 100%; min-width: 40px; padding: 11px 14px; border: 1px solid var(--chat-bubble-border); border-radius: 6px; background: var(--chat-inbound); color: var(--chat-text); line-height: 1.65; }
.cmd-bubble::before { content: ''; position: absolute; top: 13px; left: -5px; width: 8px; height: 8px; background: inherit; border: inherit; border-top: 0; border-right: 0; transform: rotate(45deg); }
.cmd-bubble.is-outbound { background: var(--chat-outbound); border-color: var(--chat-outbound-border); color: var(--chat-outbound-text); }
.cmd-bubble.is-outbound::before { left: auto; right: -5px; border: inherit; border-bottom: 0; border-left: 0; }
.cmd-bubble > p { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; }
.cmd-reply-ref { margin: 10px 0 0; padding: 7px 0 0 9px; border: 0; border-top: 1px solid color-mix(in srgb, currentColor 12%, transparent); border-left: 2px solid color-mix(in srgb, currentColor 24%, transparent); color: inherit; opacity: .72; font-size: 11px; line-height: 1.5; }
.cmd-reply-ref > span { display: block; font-weight: 600; overflow-wrap: anywhere; }
.cmd-reply-ref p { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; margin: 2px 0 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.cmd-message-footer { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 12px; max-width: 100%; margin-top: 5px; min-height: 20px; font-size: 11px; line-height: 1.6; color: var(--as-text-secondary, #6b7280); }
.is-outbound .cmd-message-footer { justify-content: flex-end; }
.cmd-message-status { opacity: .85; }
.cmd-message-status.is-failed { color: var(--as-danger, #dc2626); opacity: 1; }
.cmd-message-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.cmd-message-details dl { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 4px 10px; margin: 8px 0; width: 100%; }
.cmd-message-details dd { margin: 0; overflow-wrap: anywhere; }
.cmd-message-details[data-state="open"] { flex-basis: 100%; }
.cmd-message-error { margin: 4px 0 0; color: var(--as-danger, #dc2626); font-size: 12px; overflow-wrap: anywhere; }
.cmd-msg.is-internal { justify-content: center; padding-block: 6px; }
.is-internal > .cmd-avatar { background: #eee5cf; color: #806b38; }
.cmd-bubble.is-internal { background: var(--chat-note); border-style: dashed; }
.cmd-bubble.is-internal::before { display: none; }
.cmd-attachments { display: grid; gap: 8px; max-width: 100%; }
.cmd-bubble > p + .cmd-attachments { margin-top: 8px; }
.cmd-attachments img, .cmd-attachments video { display: block; max-width: min(300px, 100%); max-height: 240px; border-radius: 4px; object-fit: contain; }
.cmd-attachments audio { width: 280px; max-width: 100%; }
.cmd-attachments a { color: inherit; text-decoration: underline; text-underline-offset: 3px; font-size: 13px; overflow-wrap: anywhere; }
@media (max-width: 480px) {
  .cmd-avatar { width: 32px; height: 32px; flex-basis: 32px; font-size: 15px; }
  .cmd-msg { gap: 8px; }
  .cmd-message-body { max-width: calc(100% - 52px); }
  .cmd-bubble { padding: 9px 11px; }
}
</style>
