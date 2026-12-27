import { flushPromises, shallowMount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import DrawerFlowDesigner from '../panels/DrawerFlowDesigner.vue';
import AppDesignDrawer from './AppDesignDrawer.vue';
import type { AgentEntity } from '../types';

describe('application API access', () => {
  const app = { id: 'a', mode: 'agent', appCode: 'sales-agent', published: true, enableApi: false } as AgentEntity;
  function openDrawer(updateApiAccess?: (id: string, enable: boolean) => Promise<{ enableApi: boolean }>) {
    return shallowMount(AppDesignDrawer, {
      props: { open: true, app, api: { updateApiAccess } },
      global: { renderStubDefaultSlot: true, stubs: {
        AsDrawer: { template: '<section><slot name="extra" /><slot /></section>' },
        AgentApiDocs: false,
        Button: { template: '<button><slot /></button>' },
        ShadcnBoolean: {
          props: ['modelValue', 'disabled'],
          template: '<button :disabled="disabled" :aria-checked="modelValue" @click="$emit(\'update:modelValue\', !modelValue)" />',
        },
      } },
    });
  }
  const toggle = '[aria-label="启用应用 API"]';
  it('shares the confirmed state across both switches and keeps the previous value on failure', async () => {
    let resolve!: (result: { enableApi: boolean }) => void;
    const update = vi.fn().mockImplementationOnce(() => new Promise(done => { resolve = done; }))
      .mockRejectedValueOnce(new Error('保存失败'));
    const wrapper = openDrawer(update);
    try {
      await wrapper.get('[aria-label="访问 API"]').trigger('click');
      expect(wrapper.get('.api-status').text()).toBe('未开启');
      await wrapper.get('.api-top ' + toggle).trigger('click');
      expect(update).toHaveBeenCalledWith('a', true);
      expect(wrapper.get('.api-top ' + toggle).attributes('disabled')).toBeDefined();
      resolve({ enableApi: true });
      await flushPromises();
      expect(wrapper.get('.api-status').text()).toBe('已开启');
      expect(wrapper.get('.dr-bp-section ' + toggle).attributes('aria-checked')).toBe('true');
      await wrapper.get('.dr-bp-section ' + toggle).trigger('click');
      await flushPromises();
      expect(update).toHaveBeenLastCalledWith('a', false);
      expect(wrapper.get('.api-top ' + toggle).attributes('aria-checked')).toBe('true');
      expect(wrapper.emitted('save')).toBeUndefined();
      expect(wrapper.emitted('publish')).toBeUndefined();
    } finally { wrapper.unmount(); }
  });
  it('ignores late changes for a different app and distinguishes an unpublished app', async () => {
    let resolve!: (result: { enableApi: boolean }) => void;
    const wrapper = openDrawer(() => new Promise(done => { resolve = done; }));
    try {
      await wrapper.get(toggle).trigger('click');
      await wrapper.setProps({ app: { ...app, id: 'b' } });
      resolve({ enableApi: true });
      await flushPromises();
      expect(wrapper.get(toggle).attributes('aria-checked')).toBe('false');
      await wrapper.setProps({ app: { ...app, id: 'b', enableApi: true, published: false } });
      expect(wrapper.get(toggle).attributes('aria-checked')).toBe('true');
      expect(wrapper.text()).toContain('已开启，待发布');
    } finally { wrapper.unmount(); }
  });
  it.each([
    ['/api/', window.location.origin + '/api', 'sales-agent', 'sales-agent'],
    ['', window.location.origin, '', 'app-runtime'],
    ['https://host.example/proxy/', 'https://host.example/proxy', '  ', 'app-runtime'],
  ])('shows SDK and curl paths for proxy %s', async (apiBase, origin, appCode, model) => {
    const wrapper = openDrawer();
    try {
      await wrapper.setProps({ apiBase, app: { ...app, appCode } });
      await wrapper.get('[aria-label="访问 API"]').trigger('click');
      expect(wrapper.get('.api-top ' + toggle).attributes('disabled')).toBeDefined();
      const base = origin + '/agent-start/v1';
      expect(wrapper.get('.api-code').text()).toBe(base);
      const curl = wrapper.get('#ep-chat-completions pre').text();
      expect(curl).toContain(base + '/chat/completions');
      expect(curl).toContain('Authorization: Bearer $AGENTSTART_API_KEY');
      expect(curl).toContain('"model": "' + model + '"');
      expect(wrapper.get('#ep-models pre').text()).toContain(base + '/models');
      expect(wrapper.get('#ep-invocation-config pre').text()).toContain(base + '/invocation-config');
    } finally { wrapper.unmount(); }
  });
});

describe('application debug panel', () => {
  it('waits for the Chatflow draft save before mounting the chat and only forwards private variables', async () => {
    let finish!: () => void;
    const saveWorkflowDraft = vi.fn(() => new Promise<void>(resolve => { finish = resolve; }));
    const graph = { nodes: [{ id: 'custom', type: 'START', data: {
      invocation: { version: 1 }, variables: [{ name: 'query', type: 'string' }, { name: 'context', type: 'string' },
        { name: 'duration', type: 'number', defaultValue: 8, ui: { exposed: true, control: 'number' } }],
    } }], edges: [] };
    const wrapper = shallowMount(AppDesignDrawer, {
      props: { open: true, app: { id: 'app', mode: 'chatflow' } as AgentEntity, api: { saveWorkflowDraft }, chatConfig: { src: '/chat/' } },
      global: { renderStubDefaultSlot: true, stubs: {
        AsDrawer: { template: '<section><slot name="extra" /><slot /></section>' }, Button: { template: '<button><slot /></button>' },
      } },
    });
    try {
      wrapper.findComponent(DrawerFlowDesigner).props('registerDesigner')({ getFlowInfo: () => graph });
      await wrapper.vm.$nextTick();
      await wrapper.findAll('button').find(b => b.text() === '调试')!.trigger('click');
      expect(saveWorkflowDraft).toHaveBeenCalledWith('app', graph);
      expect(wrapper.findComponent({ name: 'ChatIframePanel' }).exists()).toBe(false);
      finish();
      await flushPromises();
      expect(wrapper.findComponent({ name: 'ChatIframePanel' }).props('variables')).toMatchObject([{ name: 'context' }]);
    } finally { wrapper.unmount(); }
  });
  it.each(['workflow', 'chatflow'] as const)('keeps %s debug content inside the modal drawer', async (mode) => {
    const wrapper = shallowMount(AppDesignDrawer, {
      props: {
        open: false,
        app: null,
        chatConfig: { src: '/chat/', params: { appId: 'app-debug' } },
      },
      global: {
        renderStubDefaultSlot: true,
        stubs: {
          AsDrawer: { template: '<section data-modal-drawer><slot name="extra" /><slot /></section>' },
          Button: { template: '<button><slot /></button>' },
          teleport: false,
        },
      },
    });
    try {
      await wrapper.setProps({ open: true, app: { id: 'app-debug', name: 'Debug app', mode } as AgentEntity });
      const debug = wrapper.findAll('button').find(button => button.text() === '调试');
      expect(debug).toBeDefined();
      expect(wrapper.find('.dr-debug-panel').exists()).toBe(false);
      await debug!.trigger('click');
      expect(wrapper.find('[data-modal-drawer] .dr-debug-panel').exists()).toBe(true);
      const panel = wrapper.findComponent({ name: mode === 'workflow' ? 'WorkflowDebugPanel' : 'ChatIframePanel' });
      expect(panel.exists()).toBe(true);
      panel.vm.$emit('close');
      await wrapper.vm.$nextTick();
      expect(wrapper.find('.dr-debug-panel').exists()).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });
});

describe('agent app shared configuration', () => {
  it('uses the workflow Agent controls and round-trips all capability and execution settings', async () => {
    const wrapper = shallowMount(AppDesignDrawer, {
      props: {
        open: true,
        app: {
          id: 'agent-shared', name: '业务智能体', mode: 'agent', strategy: 'REACT',
          runtimeType: 'NATIVE', maxIterations: 8, maxModelCalls: 10, maxToolCalls: 12,
          memoryEnabled: false, memoryWindow: 15,
          toolNamesJson: '["search"]', skillIdsJson: '["skill-1"]', datasetIdsJson: '["kb-1"]',
          agentModeJson: JSON.stringify({ custom: 'keep', tools: [
            { name: 'search', enabled: true }, { name: 'mail', enabled: false },
          ], mcpServers: [{ id: 'mcp-1', name: '业务 MCP', transport: 'HTTP', enabled: true }] }),
          retrievalConfigJson: JSON.stringify({ method: 'HYBRID', topK: 9, agentRag: {
            promptSupplement: '优先现行规范', maxQueries: 4, maxRounds: 2, topK: 5,
          } }),
        } as AgentEntity,
      },
      global: {
        renderStubDefaultSlot: true,
        stubs: {
          AsDrawer: { template: '<section><slot name="extra" /><slot /></section>' },
          Button: { template: '<button><slot /></button>' },
        },
      },
    });
    try {
      const capabilities = wrapper.findComponent({ name: 'AgentCapabilities' });
      const execution = wrapper.findComponent({ name: 'AgentExecutionConfig' });
      expect(capabilities.exists()).toBe(true);
      expect(execution.exists()).toBe(true);
      const original = capabilities.props('modelValue');
      expect(original.tools.map((tool: any) => tool.enabled)).toEqual([true, false]);
      expect(original.ragConfig.promptSupplement).toBe('优先现行规范');
      expect(original.agentParameters.mcpServers[0].id).toBe('mcp-1');
      capabilities.vm.$emit('update:modelValue', { ...original, datasetIds: ['kb-1', 'kb-2'],
        ragConfig: { promptSupplement: '按产品分别检索', maxQueries: 6, maxRounds: 3, topK: 7 },
      });
      await wrapper.vm.$nextTick();
      execution.vm.$emit('update:modelValue', { ...execution.props('modelValue'), strategy: 'FUNCTION_CALLING', maxIterations: 12, maxModelCalls: 16, maxToolCalls: 18, maxTotalTokens: 20000, memoryEnabled: true, memoryWindow: 25 });
      await wrapper.vm.$nextTick();
      const save = wrapper.findAll('button').find(button => button.text() === '保存');
      expect(save).toBeDefined();
      await save!.trigger('click');
      const payload: any = wrapper.emitted('save')![0][0];
      expect(payload.toolNames).toEqual(['search']);
      expect(payload.agentMode.tools[1]).toMatchObject({ name: 'mail', enabled: false });
      expect(payload.agentMode.custom).toBe('keep');
      expect(payload.agentMode.mcpServers[0].id).toBe('mcp-1');
      expect(payload.datasetIds).toEqual(['kb-1', 'kb-2']);
      expect(payload.skillIds).toEqual(['skill-1']);
      expect(payload).toMatchObject({ strategy: 'FUNCTION_CALLING', maxIterations: 12, maxModelCalls: 16, maxToolCalls: 18, maxTotalTokens: 20000, memoryEnabled: true, memoryWindow: 25 });
      expect(JSON.parse(payload.retrievalConfigJson)).toEqual({ method: 'HYBRID', topK: 9,
        agentRag: { promptSupplement: '按产品分别检索', maxQueries: 6, maxRounds: 3, topK: 7 },
      });
      await wrapper.setProps({ open: false });
      await wrapper.setProps({ open: true, app: { ...wrapper.props('app')!, ...payload,
        agentModeJson: JSON.stringify(payload.agentMode), datasetIdsJson: JSON.stringify(payload.datasetIds),
      } });
      const reopened = wrapper.findComponent({ name: 'AgentCapabilities' }).props('modelValue');
      expect(reopened.datasetIds).toEqual(['kb-1', 'kb-2']);
      expect(reopened.ragConfig.promptSupplement).toBe('按产品分别检索');
      expect(reopened.tools[1].enabled).toBe(false);
    } finally { wrapper.unmount(); }
  });
});
