import type { ChannelConnection, ChannelEvent } from './types';

export function messageTimestamp(event: ChannelEvent) {
  return (event.direction === 'OUTBOUND' ? event.sentAt : undefined) || event.eventTime || event.createdAt;
}

export function messageTime(event: ChannelEvent) {
  const value = Date.parse(messageTimestamp(event) || '');
  return Number.isFinite(value) ? value : 0;
}

export function messageName(event: ChannelEvent, connections: ChannelConnection[] = []) {
  const payload = event.contentPayload ?? {};
  const provided = payload.senderName || payload.displayName;
  if (typeof provided === 'string' && provided.trim()) return provided.trim();
  if (event.direction === 'INBOUND') return event.senderId || '外部用户';
  if (event.direction === 'INTERNAL') return event.senderActorId || '内部备注';
  if (event.senderType === 'AGENT') return '智能助手';
  return connections.find(row => row.id === event.connectionId || row.runtimeAccountId === event.accountId)?.name
    || event.senderActorId || '我';
}

export function avatarInitial(name: string) {
  return Array.from(name.trim())[0]?.toLocaleUpperCase() || '?';
}

export function messagePreview(event?: ChannelEvent) {
  if (!event) return '原消息未加载';
  if (event.content?.trim()) return event.content.replace(/\s+/g, ' ').trim();
  return ({ IMAGE: '[图片]', AUDIO: '[语音]', VIDEO: '[视频]', FILE: '[文件]' } as Record<string, string>)[
    event.attachments?.[0]?.type || event.messageType || ''
  ] || '[非文本消息]';
}

export interface ChannelChatEntry { event: ChannelEvent; source?: ChannelEvent; legacyReply: boolean }

/** APIs return newest first; chat reads oldest first, without mutating their results. */
export function chatEntries(events: ChannelEvent[], referenceEvents: ChannelEvent[] = events): ChannelChatEntry[] {
  const sources = new Map(referenceEvents.map(event => [event.id, event]));
  const linked = new Set(referenceEvents.filter(event => event.direction === 'OUTBOUND').map(event => event.replyToEventId));
  return [...events].sort((a, b) => messageTime(a) - messageTime(b)).flatMap(event => {
    const entries: ChannelChatEntry[] = [{ event, source: sources.get(event.replyToEventId || ''), legacyReply: false }];
    // Older records stored an Agent's response on the inbound event itself.
    if (event.direction === 'INBOUND' && event.replyContent && !linked.has(event.id)) {
      entries.push({
        event: { ...event, id: `legacy-reply:${event.id}`, direction: 'OUTBOUND', senderType: 'AGENT',
          senderActorId: undefined, contentPayload: {}, content: event.replyContent, attachments: [],
          messageType: 'TEXT', status: 'AGENT_REPLIED', errorMessage: undefined, replyContent: undefined,
          replyToEventId: event.id },
        source: event, legacyReply: true,
      });
    }
    return entries;
  });
}

/** Local timestamps returned without an offset retain their server-supplied wall time. */
export function formatChannelTime(value?: string) {
  if (!value) return '—';
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return '—';
  const pad = (part: number) => String(part).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

export function messageKind(event: ChannelEvent) {
  if (event.direction === 'INTERNAL') return '内部备注';
  if (event.direction === 'INBOUND') return '接收';
  return event.replyToEventId ? '发送 · 回复消息' : '发送 · 直接发送';
}
