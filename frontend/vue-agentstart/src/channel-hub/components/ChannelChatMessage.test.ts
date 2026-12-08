import { mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import ChannelChatMessage from './ChannelChatMessage.vue';
import type { ChannelEvent } from '../types';

const original: ChannelEvent = { id: 'inbound', tenantId: 'default', provider: 'native', channelId: 'email',
  accountId: 'mailbox', senderId: '李女士', direction: 'INBOUND', content: '发货了吗？', handled: false, status: 'RECEIVED' };
const props = (event = original) => ({ event, connections: [], status: '已接收' });

describe('ChannelChatMessage', () => {
  it('shows external messages with their name and initial avatar on the left', () => {
    const wrapper = mount(ChannelChatMessage, { props: props() });
    expect(wrapper.classes()).toContain('is-inbound');
    expect(wrapper.get('.cmd-sender').text()).toBe('李女士');
    expect(wrapper.get('.cmd-avatar').text()).toBe('李');
    expect(wrapper.get('.cmd-bubble').text()).toBe('发货了吗？');
  });

  it('places an outgoing reply above a compact quote of the original message', () => {
    const wrapper = mount(ChannelChatMessage, { props: { ...props({ ...original, id: 'outbound',
      direction: 'OUTBOUND', senderType: 'AGENT', content: '今天已发货。', replyToEventId: original.id }), source: original } });
    expect(wrapper.classes()).toContain('is-outbound');
    expect(wrapper.get('.cmd-sender').text()).toBe('智能助手');
    const bubble = wrapper.get('.cmd-bubble');
    expect(bubble.element.firstElementChild?.textContent).toBe('今天已发货。');
    expect(bubble.element.lastElementChild?.className).toBe('cmd-reply-ref');
    expect(wrapper.get('.cmd-reply-ref').text()).toContain('李女士');
    expect(wrapper.get('.cmd-reply-ref').text()).toContain('发货了吗？');
  });

  it('falls back to the initial after an avatar image fails', async () => {
    const wrapper = mount(ChannelChatMessage, { props: props({ ...original,
      contentPayload: { senderAvatarUrl: 'https://example.com/avatar.png' } }) });
    await wrapper.get('.cmd-avatar img').trigger('error');
    expect(wrapper.find('.cmd-avatar img').exists()).toBe(false);
    expect(wrapper.get('.cmd-avatar').text()).toBe('李');
  });

  it('keeps errors visible, technical details collapsed, and renders outgoing media', () => {
    const wrapper = mount(ChannelChatMessage, { props: props({ ...original, direction: 'OUTBOUND',
      status: 'FAILED', errorMessage: '发送失败，请重试', platformMessageId: 'platform-1',
      attachments: [{ type: 'IMAGE', url: '/image.png', name: '发货凭证' }] }) });
    expect(wrapper.get('[role="alert"]').text()).toContain('发送失败');
    expect(wrapper.get('.cmd-message-details button').attributes('aria-expanded')).toBe('false');
    expect(wrapper.get('.cmd-attachments img').attributes('alt')).toBe('发货凭证');
  });

  it('clearly identifies internal notes without presenting them as outgoing messages', () => {
    const wrapper = mount(ChannelChatMessage, { props: props({ ...original, direction: 'INTERNAL' }) });
    expect(wrapper.classes()).toContain('is-internal');
    expect(wrapper.classes()).not.toContain('is-outbound');
    expect(wrapper.text()).toContain('仅内部可见');
  });
  it('shows full receive timestamps and the actual outbound send timestamp', () => {
    const received = mount(ChannelChatMessage, { props: props({ ...original, eventTime: '2026-11-28T09:01:02' }) });
    expect(received.get('time').text()).toBe('2026-11-28 09:01:02');
    const sent = mount(ChannelChatMessage, { props: props({ ...original, direction: 'OUTBOUND',
      eventTime: '2026-11-28T09:01:02', sentAt: '2026-11-28T09:03:04' }) });
    expect(sent.get('time').text()).toBe('2026-11-28 09:03:04');
    expect(sent.get('time').attributes('title')).toBe('发送时间 2026-11-28 09:03:04');
  });

});
