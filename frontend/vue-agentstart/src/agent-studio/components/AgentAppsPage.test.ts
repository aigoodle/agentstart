import { flushPromises, mount } from '@vue/test-utils';
import { routerKey } from 'vue-router';
import { describe, expect, it, vi } from 'vitest';
import AgentAppsPage from './AgentAppsPage.vue';
import AgentChatPage from './AgentChatPage.vue';
import AppDesignDrawer from './AppDesignDrawer.vue';
import type { AgentStudioApi } from '../adapters/springAgentStart';

const agentConfiguration = vi.hoisted(() => ({
  getModelConfig: vi.fn(), update: vi.fn(),
}));

vi.mock('../../client', async (importOriginal) => ({
  ...await importOriginal<typeof import('../../client')>(),
  createAgentStartClient: () => ({
    agents: {
      ...agentConfiguration,
      listVersions: async () => [],
      list: async () => [
        { id: 'a', name: '视频剪辑', published: true, mode: 'workflow' },
        { id: 'b', name: '创作助手', instructions: '生成视频脚本', mode: 'agent' },
        { id: 'c', name: '知识问答', published: true, mode: 'chat' },
      ],
      listRuntimes: async () => [],
      listToolsLite: async () => [],
      listDatasetsLite: async () => [],
    },
    models: { list: async () => [] },
  }),
}));

describe('AgentAppsPage', () => {
  it('loads the separate Agent model configuration and persists a typed userInputForm', async () => {
    const form = { invocation: { version: 1 }, variables: [{ name: 'featured', type: 'boolean', defaultValue: false,
      ui: { exposed: true, control: 'switch' } }] };
    agentConfiguration.getModelConfig.mockResolvedValue({ userInputFormJson: JSON.stringify(form) });
    const wrapper = mount(AgentAppsPage, {
      global: {
        provide: { [routerKey as symbol]: { push: vi.fn() } },
        stubs: { AppDesignDrawer: true, CreateAppModal: true, AppPermissionsModal: true },
      },
    });
    try {
      await flushPromises();
      await wrapper.findAll('.aa-title').find(item => item.text() === '创作助手')!.trigger('click');
      await flushPromises();
      const drawer = wrapper.findComponent(AppDesignDrawer);
      expect(agentConfiguration.getModelConfig).toHaveBeenCalledWith('b');
      expect(drawer.props('app')?.userInputFormJson).toBe(JSON.stringify(form));
      drawer.vm.$emit('save', { appId: 'b', mode: 'agent', userInputForm: form });
      await flushPromises();
      expect(agentConfiguration.update).toHaveBeenCalledWith('b', expect.objectContaining({ userInputForm: form }));
      expect(drawer.props('app')?.userInputFormJson).toBe(JSON.stringify(form));
    } finally { wrapper.unmount(); }
  });
  it('keeps counts, search and publication filters in sync across layouts', async () => {
    const wrapper = mount(AgentAppsPage, {
      global: {
        provide: { [routerKey as symbol]: { push: vi.fn() } },
        stubs: { AppDesignDrawer: true, CreateAppModal: true, AppPermissionsModal: true },
      },
    });
    try {
      await flushPromises();
      const titles = () => wrapper.findAll('.aa-title').map(item => item.text());
      const search = wrapper.get('.aa-search input');
      await search.setValue('视频');
      expect(wrapper.findAll('.aa-pub-count').map(item => item.text())).toEqual(['2', '1', '1']);
      await wrapper.findAll('.aa-pub-tab')[2]!.trigger('click');
      expect(titles()).toEqual(['创作助手']);
      await wrapper.get('[aria-label="列表视图"]').trigger('click');
      expect(wrapper.get('[aria-label="列表视图"]').attributes('aria-pressed')).toBe('true');
      expect(titles()).toEqual(['创作助手']);
      await search.setValue('知识');
      await wrapper.get('.as-management-empty button').trigger('click');
      expect(titles()).toEqual(['视频剪辑', '创作助手', '知识问答']);
      expect((search.element as HTMLInputElement).value).toBe('');
    } finally {
      wrapper.unmount();
    }
  });
});

describe('AgentChatPage', () => {
  it('allows multiline input and disables sending when the field is blank', async () => {
    const api = {
      getAgent: async () => ({ id: 'a', name: '创作助手' }),
      fetchAgentTools: async () => [],
      fetchConversations: async () => [],
    } as unknown as AgentStudioApi;
    const wrapper = mount(AgentChatPage, { props: { agentId: 'a', api } });
    try {
      await flushPromises();
      const input = wrapper.get('.chat-composer textarea');
      const send = wrapper.get('.chat-composer button');
      expect(send.attributes('disabled')).toBeDefined();
      await input.setValue('第一行\n第二行');
      expect(send.attributes('disabled')).toBeUndefined();
      await input.setValue('   ');
      expect(send.attributes('disabled')).toBeDefined();
    } finally {
      wrapper.unmount();
    }
  });
});
