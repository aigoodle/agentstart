import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createAgentStartClient, type MemoryEntry, type MemoryNamespace, type MemoryResults } from '../client';
import MemoryHubApp from './MemoryHubApp.vue';

const entry: MemoryEntry = {
  id: '1', content: '偏好高铁 [G1] <b>原始文本</b>', tier: 'LONG_TERM', role: 'FACT',
  updatedAt: '2026-01-01T00:00:00Z', appId: 'app', conversationId: 'session',
};
const owners = async () => ({
  total: 2, records: ['alice', 'bob'].map(ownerId => ({ ownerId, conversations: 1, updatedAt: entry.updatedAt })),
});
const result = (record = entry): MemoryResults => ({
  total: 1, records: [record], workspaceIncomplete: false,
  counts: { ALL: 1, SHORT_TERM: 0, LONG_TERM: 1, CONVERSATION: 2, REVIEW: 0 },
});
const render = (api: MemoryNamespace) => mount(MemoryHubApp, { props: { api } });
let wrapper: ReturnType<typeof render>;
afterEach(() => { wrapper?.unmount(); });

describe('MemoryHubApp', () => {
  it('filters a single owner, highlights literal matches safely and opens the full source without the keyword', async () => {
    const search = vi.fn<MemoryNamespace['search']>().mockResolvedValue(result());
    wrapper = render({ owners, search });
    await flushPromises();
    await wrapper.get('[data-view="LONG_TERM"]').trigger('click');
    await wrapper.get('[aria-label="检索记忆"]').setValue('[G1]');
    await wrapper.get('form').trigger('submit');
    await flushPromises();
    expect(search.mock.calls.at(-1)?.[0]).toMatchObject({ ownerId: 'alice', view: 'LONG_TERM', keyword: '[G1]', page: 1 });
    expect(wrapper.get('.memory-entry mark').text()).toBe('[G1]');
    expect(wrapper.find('.memory-entry b').exists()).toBe(false);
    search.mockResolvedValueOnce(result({ ...entry, content: '用户的原话', tier: 'CONVERSATION' }));
    await wrapper.get('.memory-entry').trigger('click');
    await flushPromises();
    expect(search.mock.calls.at(-1)?.[0]).toEqual({
      ownerId: 'alice', view: 'CONVERSATION', conversationId: 'session', appId: 'app', page: 1, pageSize: 10,
    });
    expect(document.querySelector('.memory-detail article')?.textContent).toContain('用户的原话');
    document.querySelectorAll<HTMLButtonElement>('.memory-detail .as-filter-tabs button')[2]!.click();
    await flushPromises();
    expect(search.mock.calls.at(-1)?.[0]).toMatchObject({
      ownerId: 'alice', conversationId: 'session', appId: 'app', view: 'LONG_TERM', page: 1,
    });
  });

  it('aborts obsolete requests and ignores a late response for the previous owner', async () => {
    let old!: (data: MemoryResults) => void;
    const search = vi.fn<MemoryNamespace['search']>()
      .mockImplementationOnce(() => new Promise(resolve => { old = resolve; }))
      .mockResolvedValue(result({ ...entry, content: '只属于 Bob', issue: 'NO_SOURCE' }));
    wrapper = render({ owners, search });
    await flushPromises();
    await wrapper.findAll('.owner-row')[1]!.trigger('click');
    await flushPromises();
    expect(search.mock.calls[0]?.[1]?.signal?.aborted).toBe(true);
    old(result());
    await flushPromises();
    expect(wrapper.text()).not.toContain('高铁');
    expect(wrapper.text()).toContain('只属于 Bob');
    expect(wrapper.text()).toContain('缺少来源会话');
    await wrapper.get('[data-view="REVIEW"]').trigger('click');
    expect(search.mock.calls.at(-1)?.[0]).toMatchObject({ ownerId: 'bob', view: 'REVIEW' });
  });

  it('does not equate a failed request or a transcript-only user with lost memory', async () => {
    const search = vi.fn<MemoryNamespace['search']>().mockRejectedValueOnce({ status: 403 })
      .mockResolvedValue({ ...result(), records: [], total: 0,
        counts: { ALL: 0, SHORT_TERM: 0, LONG_TERM: 0, CONVERSATION: 2, REVIEW: 0 } });
    wrapper = render({ owners, search });
    await flushPromises();
    expect(wrapper.text()).toContain('仅租户管理员');
    await wrapper.get('.as-inline-notice button').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('暂无有效记忆');
    await wrapper.get('.record-empty button').trigger('click');
    expect(search.mock.calls.at(-1)?.[0].view).toBe('CONVERSATION');
  });

  it('uses the configured client prefix and keeps personal identifiers out of the URL', async () => {
    const fetch = vi.fn(async (_url: string | URL | Request, _init?: RequestInit) =>
      Response.json({ code: 'ok', data: result() }));
    const client = createAgentStartClient({ baseUrl: '/console', fetch });
    const query = { ownerId: 'alice', view: 'ALL' as const, keyword: 'private', page: 1, pageSize: 10 };
    await client.memory.search(query);
    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe('/console/agent-start/memories/search');
    expect(init?.method).toBe('POST');
    expect(JSON.parse(String(init?.body))).toEqual(query);
  });
});
