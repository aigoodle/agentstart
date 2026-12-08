import { describe, expect, it } from 'vitest';
import { avatarInitial, chatEntries, messageName, messagePreview, formatChannelTime, messageKind } from './channel-chat';
import type { ChannelEvent } from './types';

const event = (id: string, overrides: Partial<ChannelEvent> = {}): ChannelEvent => ({
  id, tenantId: 'default', provider: 'native', channelId: 'email', accountId: 'mailbox',
  direction: 'INBOUND', senderId: '张女士', content: '请问订单发货了吗？', handled: false, status: 'RECEIVED',
  createdAt: '2026-11-28T10:00:00', ...overrides,
});

describe('channel chat presentation', () => {
  it('orders messages chronologically and keeps replies independent on the right', () => {
    const inbound = event('incoming');
    const outbound = event('outgoing', { direction: 'OUTBOUND', replyToEventId: inbound.id, createdAt: '2026-11-28T10:01:00' });
    const events = [outbound, inbound];
    const result = chatEntries(events);
    expect(result.map(row => row.event.id)).toEqual(['incoming', 'outgoing']);
    expect(result[1].source).toBe(inbound);
    expect(events[0]).toBe(outbound);
  });

  it('renders a legacy embedded response once and removes it when the real outbound record exists', () => {
    const inbound = event('incoming', { replyContent: '已经发货。' });
    const entries = chatEntries([inbound]);
    expect(entries[1]).toMatchObject({ source: inbound, legacyReply: true, event: {
      direction: 'OUTBOUND', senderType: 'AGENT', content: '已经发货。', replyToEventId: inbound.id,
    } });
    const outbound = event('outgoing', { direction: 'OUTBOUND', replyToEventId: inbound.id });
    expect(chatEntries([inbound, outbound]).filter(row => row.legacyReply)).toHaveLength(0);
  });

  it('resolves quotes from other loaded pages and leaves a placeholder for unavailable originals', () => {
    const inbound = event('original');
    const outbound = event('reply', { direction: 'OUTBOUND', replyToEventId: 'original' });
    expect(chatEntries([outbound], [inbound, outbound])[0].source).toBe(inbound);
    expect(messagePreview(chatEntries([outbound])[0].source)).toBe('原消息未加载');
    expect(messagePreview(event('image', { content: '', messageType: 'IMAGE' }))).toBe('[图片]');
  });

  it('uses external names, mailbox names and Unicode avatar initials', () => {
    expect(messageName(event('inbound'))).toBe('张女士');
    expect(avatarInitial('张女士')).toBe('张');
    expect(avatarInitial('alice@example.com')).toBe('A');
    expect(avatarInitial('🦊客服')).toBe('🦊');
    expect(messageName(event('outbound', { direction: 'OUTBOUND' }), [{ runtimeAccountId: 'mailbox', name: '客服邮箱' } as any])).toBe('客服邮箱');
    expect(messageName(event('named', { contentPayload: { senderName: '王先生' } }))).toBe('王先生');
  });
  it('uses complete fixed-width timestamps and explicit send intent', () => {
    expect(formatChannelTime('2026-01-02T03:04:05')).toBe('2026-01-02 03:04:05');
    expect(formatChannelTime('invalid')).toBe('—');
    expect(messageKind(event('in'))).toBe('接收');
    expect(messageKind(event('out', { direction: 'OUTBOUND' }))).toBe('发送 · 直接发送');
    expect(messageKind(event('reply', { direction: 'OUTBOUND', replyToEventId: 'in' }))).toBe('发送 · 回复消息');
  });

});
