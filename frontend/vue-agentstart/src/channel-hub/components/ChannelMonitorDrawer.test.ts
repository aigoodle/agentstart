import { DOMWrapper, flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import ChannelMonitorDrawer from './ChannelMonitorDrawer.vue';

const mounted: ReturnType<typeof mount>[] = [];
afterEach(() => { mounted.splice(0).forEach(wrapper => wrapper.unmount()); document.body.innerHTML = ''; });
const body = () => new DOMWrapper(document.body);
const inbound = { id: 'original', tenantId: 'default', provider: 'native', channelId: 'email', connectionId: 'mailbox',
  accountId: 'mailbox', conversationId: 'alice@example.com', senderId: 'alice@example.com', direction: 'INBOUND', content: '请回复订单进度',
  createdAt: '2026-11-28T10:01:02', handled: false, status: 'RECEIVED' };
function setup(extraChannels: Record<string, unknown> = {}) {
  const channels = {
    numberedChannelConversations: vi.fn().mockResolvedValue({ items: [{ id: 'conversation', tenantId: 'default', provider: 'native',
      channelId: 'email', connectionId: 'mailbox', accountId: 'mailbox', ownerId: 'default', conversationId: 'alice@example.com',
      status: 'BOT_ACTIVE', lastEventId: inbound.id, lastMessageAt: inbound.createdAt, lastMessagePreview: inbound.content }],
      lastMessages: [inbound], total: 21, page: 1, pageSize: 10 }),
    pageChannelEvents: vi.fn().mockResolvedValue({ items: [inbound, { ...inbound, id: 'reply', direction: 'OUTBOUND', senderType: 'AGENT', content: '已发货', replyToEventId: inbound.id }], hasMore: false }),
    numberedChannelEvents: vi.fn().mockImplementation(async (params) => ({
      items: params.direction === 'OUTBOUND' ? [{ ...inbound, id: 'reply', direction: 'OUTBOUND', replyToEventId: inbound.id, content: '已发货' }] : [inbound],
      references: [inbound], total: 45, page: params.page, pageSize: params.pageSize,
    })),
  };
  Object.assign(channels, extraChannels);
  const wrapper = mount(ChannelMonitorDrawer, { attachTo: document.body, props: { open: true,
    channel: { provider: 'native', channelId: 'email', name: 'Email', installed: true, enabled: true, runtimeStatus: 'ONLINE' },
    connections: [{ id: 'mailbox', runtimeAccountId: 'mailbox', name: '商务邮箱' } as any], events: [], client: { channels } as any } });
  mounted.push(wrapper);
  return { wrapper, channels };
}

describe('ChannelMonitorDrawer numbered browsing', () => {
  it('keeps timeline unfiltered and moves server-side filters and pagination to the queue', async () => {
    const { channels } = setup(); await flushPromises();
    expect(body().find('.cmd-direction-tabs').exists()).toBe(false);
    expect(body().find('button[aria-label="下一页"]').exists()).toBe(false);
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    await body().get('button[aria-label="下一页"]').trigger('click'); await flushPromises();
    expect(channels.numberedChannelConversations).toHaveBeenLastCalledWith(expect.objectContaining({ page: 2, pageSize: 10, channelId: 'email' }));
    await body().findAll('.cmd-direction-tabs button').find(button => button.text() === '发送')!.trigger('click'); await flushPromises();
    expect(channels.numberedChannelConversations).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1, direction: 'OUTBOUND' }));
    expect(channels.numberedChannelEvents).toHaveBeenLastCalledWith(expect.not.objectContaining({ direction: 'OUTBOUND' }));
  });

  it('shows compact contact/account/direction rows and binds a conversation to its mailbox', async () => {
    const { channels } = setup(); await flushPromises();
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    const row = body().get('.cmd-conversation');
    expect(row.get('b').text()).toBe('alice@example.com');
    expect(row.get('.cmd-account-label').text()).toBe('商务邮箱');
    expect(row.get('.cmd-direction-label').text()).toBe('接收');
    expect(row.get('time').text()).toBe('2026-11-28 10:01:02');
    expect(row.text()).not.toContain('default');
    await row.findAll('button').find(button => button.text() === '查看消息')!.trigger('click'); await flushPromises();
    expect(channels.pageChannelEvents).toHaveBeenLastCalledWith(expect.objectContaining({ connectionId: 'mailbox', conversationId: 'alice@example.com' }));
    expect(body().get('.cmd-view-tabs button.active').text()).toBe('会话队列');
    expect(row.findAll('.cmd-inline-messages .cmd-msg')).toHaveLength(1);
    expect(row.find('.cmd-inline-messages .is-inbound').exists()).toBe(true);
    await row.get('.cmd-context-toggle').trigger('click'); await flushPromises();
    expect(row.find('.cmd-inline-messages .is-outbound').exists()).toBe(true);
    expect(row.get('.cmd-reply-ref').text()).toContain('请回复订单进度');
  });
  it('opens structured details with consistently sized actions and a separate close action', async () => {
    setup(); await flushPromises();
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    const row = body().get('.cmd-conversation');
    expect(row.find('.cmd-queue-details').exists()).toBe(false);
    await row.get('.cmd-toggle-details').trigger('click');
    expect(row.get('.cmd-toggle-details').attributes('aria-expanded')).toBe('true');
    expect(row.get('.cmd-queue-details dl').text()).toContain('未分配');
    const actions = row.findAll('.cmd-detail-toolbar button');
    expect(actions.map(button => button.text())).toEqual(['内部备注', '关闭会话']);
    expect(actions.every(button => button.classes().includes('cmd-card-action'))).toBe(true);
    expect(actions[1].classes()).toContain('is-danger');
    await row.get('.cmd-toggle-details').trigger('click');
    expect(row.find('.cmd-queue-details').exists()).toBe(false);
  });

  it('starts at the bottom, prepends history without moving the visible message, and keeps history across refreshes', async () => {
    const events = Array.from({ length: 8 }, (_, i) => ({ ...inbound, id: `message-${i}`,
      createdAt: `2026-11-28T10:0${i}:00` }));
    let refreshed = false;
    let releaseInitial!: (value: any) => void;
    const initial = new Promise(resolve => { releaseInitial = resolve; });
    const timeline = vi.fn().mockImplementation(async ({ cursor }) => cursor
      ? { items: [events[4], ...events.slice(0, 4)], references: [], total: 8, hasMore: false }
      : { items: refreshed ? [...events.slice(4), { ...inbound, id: 'newest', createdAt: '2026-11-28T10:10:00' }] : events.slice(4),
        references: [], total: refreshed ? 9 : 8, nextCursor: 'older-cursor', hasMore: true });
    timeline.mockImplementationOnce(() => initial);
    const { wrapper } = setup({ timelineChannelEvents: timeline });
    await flushPromises();
    const viewport = body().get('.cmd-chat').element as HTMLElement;
    Object.defineProperties(viewport, {
      clientHeight: { get: () => 200 },
      scrollHeight: { get: () => viewport.querySelectorAll('.cmd-msg').length * 100 },
    });
    const rect = vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function(this: HTMLElement) {
      const messages = [...viewport.querySelectorAll('.cmd-msg')];
      const top = this === viewport ? 0 : Math.max(0, messages.indexOf(this)) * 100 - viewport.scrollTop;
      return { top, bottom: top + (this === viewport ? 200 : 100), height: 100, left: 0, right: 400, width: 400, x: 0, y: top, toJSON: () => ({}) };
    });
    try {
      releaseInitial({ items: events.slice(4), references: [], total: 8, nextCursor: 'older-cursor', hasMore: true });
      await flushPromises();
      expect(viewport.scrollTop).toBe(400);
      expect(body().find('button[aria-label="下一页"]').exists()).toBe(false);
      viewport.scrollTop = 0;
      await body().get('.cmd-chat').trigger('scroll'); await flushPromises();
      expect(timeline).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'older-cursor', limit: 20 }));
      expect(viewport.querySelectorAll('.cmd-msg')).toHaveLength(8);
      expect(viewport.scrollTop).toBe(400);
      // Reading earlier messages must survive a live refresh without jumping to the end.
      viewport.scrollTop = 150;
      await body().get('.cmd-chat').trigger('scroll');
      refreshed = true;
      await wrapper.setProps({ events: [{ ...inbound, id: 'refresh-signal' }] }); await flushPromises();
      expect(viewport.querySelectorAll('.cmd-msg')).toHaveLength(9);
      expect(viewport.scrollTop).toBe(150);
      await wrapper.setProps({ open: false }); await wrapper.setProps({ open: true }); await flushPromises();
      const reopened = body().get('.cmd-chat').element as HTMLElement;
      // Reka may retain the viewport or mount a fresh element on reopening.
      expect(reopened.querySelectorAll('.cmd-msg')).toHaveLength(5);
    } finally { rect.mockRestore(); }
  });

  it('updates existing cards in place and preserves expanded DOM while background sorting changes', async () => {
    const { wrapper, channels } = setup(); await flushPromises();
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    await body().get('.cmd-toggle-messages').trigger('click'); await flushPromises();
    const card = body().get('.cmd-conversation').element;
    const panel = body().get('.cmd-inline-chat').element;
    let resolveQueue!: (value: any) => void;
    channels.numberedChannelConversations.mockReturnValueOnce(new Promise(resolve => { resolveQueue = resolve; }));
    await wrapper.setProps({ events: [{ ...inbound, id: 'refresh-signal' }] }); await flushPromises();
    expect(body().text()).not.toContain('正在加载会话…');
    const previous = channels.numberedChannelConversations.mock.results[0].value;
    const originalPage = await previous;
    resolveQueue({ ...originalPage, total: 22, items: [{ ...originalPage.items[0], id: 'new-conversation' }, { ...originalPage.items[0], lastMessagePreview: '刷新后的摘要' }] });
    await flushPromises();
    expect(body().get('.cmd-conversation').element).toBe(card);
    expect(body().get('.cmd-inline-chat').element).toBe(panel);
    expect(body().get('.cmd-conversation').text()).toContain('刷新后的摘要');
    expect(body().findAll('.cmd-conversation')).toHaveLength(1);
    expect(body().text()).toContain('列表有更新，点击更新排序');
    expect(body().get('.cmd-toggle-messages').attributes('aria-expanded')).toBe('true');
  });

  it('pages every message separately even for the same contact, including messages without an aggregate', async () => {
    const outbound = { ...inbound, id: 'reply', direction: 'OUTBOUND', content: '已发货', replyToEventId: inbound.id };
    const old = { ...inbound, id: 'old', conversationId: 'legacy-contact', content: '历史消息' };
    const aggregate = { id: 'real-conversation', connectionId: 'mailbox', conversationId: inbound.conversationId, status: 'BOT_ACTIVE', lockVersion: 7 };
    const messages = vi.fn().mockImplementation(async params => ({
      items: params.page === 2 ? [old] : params.direction === 'OUTBOUND' ? [outbound] : [outbound, inbound],
      references: [inbound], conversations: [aggregate], total: params.direction ? 1 : 14, page: params.page, pageSize: params.pageSize,
    }));
    const close = vi.fn().mockResolvedValue(undefined);
    const { channels } = setup({ messageChannelConversations: messages, closeChannelConversation: close }); await flushPromises();
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    expect(body().get('.cmd-view-tabs').text()).toContain('14 条消息');
    expect(body().findAll('.cmd-conversation').map(row => row.attributes('data-conversation-id'))).toEqual(['reply', 'original']);
    expect(channels.numberedChannelConversations).not.toHaveBeenCalled();
    const row = body().findAll('.cmd-conversation')[0];
    await row.get('.cmd-toggle-messages').trigger('click'); await flushPromises();
    expect(row.findAll('.cmd-inline-chat .cmd-msg')).toHaveLength(1);
    expect(row.get('.cmd-inline-chat .cmd-msg').attributes('data-event-id')).toBe('reply');
    expect(row.get('.cmd-reply-ref').text()).toContain('请回复订单进度');
    await row.get('.cmd-toggle-details').trigger('click');
    await row.findAll('.cmd-detail-toolbar button').find(button => button.text() === '关闭会话')!.trigger('click'); await flushPromises();
    expect(close).toHaveBeenCalledWith('real-conversation', 7);
    await body().get('button[aria-label="下一页"]').trigger('click'); await flushPromises();
    expect(messages).toHaveBeenLastCalledWith(expect.objectContaining({ page: 2, pageSize: 10 }));
    expect(body().findAll('.cmd-conversation')).toHaveLength(1);
    expect(body().get('.cmd-conversation').text()).toContain('历史消息');
    await body().get('.cmd-toggle-details').trigger('click');
    expect(body().find('.cmd-detail-toolbar').exists()).toBe(false);
    await body().findAll('.cmd-direction-tabs button').find(button => button.text() === '发送')!.trigger('click'); await flushPromises();
    expect(messages).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1, direction: 'OUTBOUND' }));
  });

  it('keeps each message card and its reading position mounted during message-queue polling', async () => {
    const page = { items: [inbound], references: [], conversations: [], total: 1, page: 1, pageSize: 10 };
    const messages = vi.fn().mockResolvedValue(page);
    const { wrapper } = setup({ messageChannelConversations: messages }); await flushPromises();
    await body().findAll('.cmd-view-tabs button').find(button => button.text() === '会话队列')!.trigger('click'); await flushPromises();
    await body().get('.cmd-toggle-messages').trigger('click'); await flushPromises();
    const row = body().get('.cmd-conversation').element;
    const panel = body().get('.cmd-inline-chat').element;
    messages.mockResolvedValueOnce({ ...page, items: [{ ...inbound, id: 'new-event' }, { ...inbound, content: '更新后的内容' }], total: 2 });
    await wrapper.setProps({ events: [{ ...inbound, id: 'refresh-signal' }] }); await flushPromises();
    expect(body().findAll('.cmd-conversation')).toHaveLength(1);
    expect(body().get('.cmd-conversation').element).toBe(row);
    expect(body().get('.cmd-inline-chat').element).toBe(panel);
    expect(body().text()).toContain('列表有更新');
    expect(body().text()).toContain('更新后的内容');
  });

});
