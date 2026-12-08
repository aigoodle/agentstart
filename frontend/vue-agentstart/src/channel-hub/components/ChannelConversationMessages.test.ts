import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import ChannelConversationMessages from './ChannelConversationMessages.vue';
const mounted: ReturnType<typeof mount>[] = [];
afterEach(() => { mounted.splice(0).forEach(wrapper => wrapper.unmount()); });
const source = { id: 'source', tenantId: 'default', connectionId: 'mailbox-a', accountId: 'account-a', conversationId: 'alice',
  provider: 'native', channelId: 'email', senderId: 'Alice', direction: 'INBOUND', content: '我的订单呢？',
  createdAt: '2026-11-28T10:00:00', handled: false, status: 'RECEIVED' };
const reply = { ...source, id: 'reply', direction: 'OUTBOUND', replyToEventId: source.id, content: '已发货', status: 'SENT', createdAt: '2026-11-28T10:01:00' };
function setup() {
  const timeline = vi.fn().mockResolvedValue({ items: [reply], references: [source], nextCursor: 'older', hasMore: true, total: 2 });
  const wrapper = mount(ChannelConversationMessages, { props: {
    conversation: { id: 'conversation-a', connectionId: 'mailbox-a', accountId: 'account-a', conversationId: 'alice', provider: 'native', channelId: 'email' } as any,
    connections: [], client: { channels: { timelineChannelEvents: timeline } } as any, refreshKey: 0, referenceEvents: [],
  } });
  mounted.push(wrapper); return { wrapper, timeline };
}
describe('inline conversation messages', () => {
  it('keeps both message directions together, loads earlier messages, and retains them on refresh', async () => {
    const { wrapper, timeline } = setup(); await flushPromises();
    expect(timeline).toHaveBeenCalledWith(expect.objectContaining({ connectionId: 'mailbox-a', conversationId: 'alice', limit: 20 }));
    expect(timeline.mock.calls[0][0]).not.toHaveProperty('direction');
    expect(wrapper.findAll('.cmd-msg')).toHaveLength(1);
    expect(wrapper.get('.cmd-inline-heading').text()).toContain('当前消息');
    expect(wrapper.get('.cmd-reply-ref').text()).toContain('我的订单呢？');
    await wrapper.get('.cmd-context-toggle').trigger('click'); await flushPromises();
    timeline.mockResolvedValueOnce({ items: [source, reply], references: [], nextCursor: undefined, hasMore: false, total: 2 });
    await wrapper.get('button.cmd-inline-history').trigger('click'); await flushPromises();
    expect(timeline).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'older' }));
    expect(wrapper.findAll('.cmd-msg')).toHaveLength(2);
    expect(wrapper.get('.cmd-msg.is-inbound').text()).toContain('我的订单呢？');
    const viewport = wrapper.get('.cmd-inline-chat').element;
    const height = wrapper.get('.cmd-inline-chat').attributes('style');
    timeline.mockResolvedValueOnce({ items: [{ ...reply, content: '最新答复' }], references: [source], nextCursor: 'older', hasMore: true, total: 2 });
    await wrapper.setProps({ refreshKey: 1 }); await flushPromises();
    expect(wrapper.findAll('.cmd-msg')).toHaveLength(2);
    expect(wrapper.get('.cmd-inline-chat').element).toBe(viewport);
    expect(wrapper.get('.cmd-inline-chat').attributes('style')).toBe(height);
    expect(wrapper.text()).toContain('最新答复');
    await wrapper.findAll('button').find(button => button.text() === '回复')!.trigger('click');
    expect(wrapper.emitted('reply')?.[0]?.[0]).toMatchObject({ id: 'source' });
  });
  it('opens only the chosen message, preserves that focus across refreshes, and offers its surrounding messages', async () => {
    const { wrapper, timeline } = setup(); await flushPromises();
    // The queue's current event can be older than a message received during the fetch.
    wrapper.unmount(); mounted.splice(mounted.indexOf(wrapper), 1);
    const current = mount(ChannelConversationMessages, { props: {
      conversation: { id: 'conversation-a', lastEventId: source.id, connectionId: 'mailbox-a', conversationId: 'alice' } as any,
      connections: [], client: { channels: { timelineChannelEvents: timeline } } as any, refreshKey: 0, referenceEvents: [source] as any,
    } });
    mounted.push(current); await flushPromises();
    expect(current.findAll('.cmd-msg')).toHaveLength(1);
    expect(current.get('.cmd-msg').attributes('data-event-id')).toBe(source.id);
    await current.get('.cmd-context-toggle').trigger('click'); await flushPromises();
    expect(current.findAll('.cmd-msg')).toHaveLength(2);
    expect(current.get('.cmd-current-message').attributes('data-event-id')).toBe(source.id);
    timeline.mockResolvedValueOnce({ items: [{ ...reply, id: 'new-reply', content: '新消息' }, reply], references: [source], hasMore: false, total: 3 });
    await current.setProps({ refreshKey: 1, conversation: { ...current.props('conversation'), lastEventId: 'new-reply' } }); await flushPromises();
    expect(current.findAll('.cmd-msg')).toHaveLength(3);
    await current.get('.cmd-context-toggle').trigger('click'); await flushPromises();
    expect(current.findAll('.cmd-msg')).toHaveLength(1);
    expect(current.get('.cmd-msg').attributes('data-event-id')).toBe(source.id);
  });

  it('loads through history to place an older selected message in continuous context', async () => {
    const newer = { ...reply, id: 'newer', content: '较新的消息' };
    const timeline = vi.fn().mockImplementation(async ({ cursor }) => cursor
      ? { items: [source], references: [], hasMore: false, total: 2 }
      : { items: [newer], references: [], hasMore: true, nextCursor: 'before-newer', total: 2 });
    const wrapper = mount(ChannelConversationMessages, { props: {
      conversation: { id: source.id, lastEventId: source.id, connectionId: 'mailbox-a', conversationId: 'alice', provider: 'native', channelId: 'email' } as any,
      connections: [], client: { channels: { timelineChannelEvents: timeline } } as any, refreshKey: 0, referenceEvents: [source] as any,
    } }); mounted.push(wrapper); await flushPromises();
    expect(wrapper.findAll('.cmd-msg')).toHaveLength(1);
    expect(wrapper.get('.cmd-msg').attributes('data-event-id')).toBe(source.id);
    await wrapper.get('.cmd-context-toggle').trigger('click'); await flushPromises();
    expect(timeline).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'before-newer' }));
    expect(wrapper.findAll('.cmd-msg').map(node => node.attributes('data-event-id'))).toEqual([source.id, newer.id]);
    expect(wrapper.get('.cmd-current-message').attributes('data-event-id')).toBe(source.id);
  });

});
