import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { reactive } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import type { WorkflowPluginNode } from '../../../client';
import { AgentStartClientKey } from '../../../client/vue';
import { actionsForCanvas, pluginNode } from '../utils/plugin_nodes';
import ConnectorNodeCard from './ConnectorNodeCard.vue';
import JsonSchemaForm from '../../../ui/components/JsonSchemaForm.vue';

const entry: WorkflowPluginNode = {
  pluginId: 'media.demo',
  pluginName: '示例',
  id: 'tools',
  title: '素材处理',
  icon: 'connector',
  defaults: {},
  actions: [
    {
      id: 'create',
      name: '生成',
      timeout: 'PT2M',
      inputSchema: JSON.stringify({ properties: { prompt: { type: 'string', title: '提示词' } } }),
      outputSchema: JSON.stringify({ properties: { videoUrl: { type: 'string' } } }),
      metadata: { executionMode: 'ASYNC', taskTimeoutSeconds: 600 },
    },
    {
      id: 'review',
      name: '检查',
      description: '检查素材格式',
      inputSchema: JSON.stringify({
        properties: { style: { type: 'string', title: '风格', default: '简洁' } },
      }),
      outputSchema: JSON.stringify({ properties: { valid: { type: 'boolean' } } }),
    },
  ],
};

async function openCard(listPluginNodes = vi.fn(async () => [entry])) {
  const connectors = {
    list: vi.fn(async () => []),
    listInstallations: vi.fn(async () => []),
    listConnections: vi.fn(async () => []),
  };
  const form = reactive<Record<string, any>>({
    ...pluginNode(entry).data,
    label: '自定义标题',
    inputs: { prompt: 'test' },
    inputText: '旧内容',
    taskCard: { enabled: true },
  });
  const wrapper = mount(ConnectorNodeCard, {
    props: { nodeId: 'node', modelValue: form },
    global: {
      plugins: [createPinia()],
      provide: {
        [AgentStartClientKey as symbol]: { workflows: { listPluginNodes }, connectors },
      },
    },
  });
  await flushPromises();
  return { wrapper, connectors, form };
}

describe('流程插件配置', () => {
  it('切换功能后替换参数和输出，保留节点与连接，按需请求账号', async () => {
    const { wrapper, connectors, form } = await openCard();
    try {
      expect(connectors.list).not.toHaveBeenCalled();
      expect(connectors.listConnections).not.toHaveBeenCalled();
      expect(connectors.listInstallations).not.toHaveBeenCalled();
      expect(form).toMatchObject({
        timeoutMillis: 120000,
        taskTimeoutSeconds: 600,
        workflowAsync: true,
      });
      expect(form.output[1].name).toBe('videoUrl');
      await wrapper.get('.plugin-connection select').setValue('DYNAMIC');
      form.connectionIdTemplate = '{{#start.account#}}';
      await wrapper.get('.plugin-function select').setValue('review');
      await flushPromises();
      expect(form).toMatchObject({
        actionId: 'review',
        actionName: '检查',
        workflowNodeId: 'tools',
        workflowAsync: false,
        inputText: '',
        label: '自定义标题',
        connectionSource: 'DYNAMIC',
        connectionIdTemplate: '{{#start.account#}}',
      });
      expect(form.inputs).toEqual({ style: '简洁' });
      for (const key of ['taskCard', 'taskTimeoutSeconds', 'timeoutMillis', 'actions']) {
        expect(form).not.toHaveProperty(key);
      }
      expect(form.output).toHaveLength(1);
      expect(form.output[0].children[1].children[0].name).toBe('valid');
      expect(wrapper.text()).toContain('检查素材格式');
      expect(wrapper.text()).not.toContain('提示词');
      expect(connectors.listConnections).not.toHaveBeenCalled();
      await wrapper.get('.plugin-connection select').setValue('SELECTED');
      await flushPromises();
      expect(connectors.listConnections).toHaveBeenCalledTimes(1);
      expect(connectors.listInstallations).toHaveBeenCalledTimes(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('切换编辑模式只清除已隐藏的条件字段', async () => {
    const conditional = {
      ...entry,
      actions: [
        {
          ...entry.actions[0],
          inputSchema: JSON.stringify({
            properties: {
              mode: { type: 'string', enum: ['trim', 'timeline'] },
              base: { type: 'string' },
              parameters: { type: 'object' },
            },
          }),
          metadata: {
            uiSchema: {
              fields: {
                base: { showIf: { mode: ['trim'] } },
                parameters: { widget: 'hidden' },
              },
            },
          },
        },
      ],
    };
    const { wrapper, form } = await openCard(vi.fn(async () => [conditional]));
    form.inputs = { mode: 'trim', base: '123', parameters: { ratio: '1:1' } };
    await flushPromises();
    const fields = wrapper.getComponent(JsonSchemaForm);
    await fields.get('select').setValue('timeline');
    await flushPromises();
    expect(form.inputs).toEqual({ mode: 'timeline', parameters: { ratio: '1:1' } });
    wrapper.unmount();
  });

  it('入口被移除时保留图中的输入和输出，不改用其他功能', async () => {
    const { wrapper, form } = await openCard(vi.fn(async (): Promise<WorkflowPluginNode[]> => []));
    expect(wrapper.text()).toContain('已保留原配置');
    expect(form.inputs).toEqual({ prompt: 'test' });
    expect(form.output[1].name).toBe('videoUrl');
    wrapper.unmount();
  });

  it('鉴权失败时不回退到全量连接器发现，旧版接口缺失时才回退', async () => {
    for (const status of [403, 404]) {
      const { wrapper, connectors } = await openCard(vi.fn().mockRejectedValue({ status }));
      expect(connectors.list).toHaveBeenCalledTimes(status === 404 ? 1 : 0);
      wrapper.unmount();
    }
  });

  it('循环只展示可同步执行的功能，预设入口覆盖字段默认值', () => {
    const shortcut = {
      ...entry,
      id: 'brief',
      actions: [entry.actions[1]],
      defaults: { style: '详细' },
    };
    const filtered = actionsForCanvas(
      [entry, shortcut, { ...entry, actions: [entry.actions[0]] }],
      true,
    );
    expect(filtered).toHaveLength(2);
    expect(filtered[0].actions.map((item) => item.id)).toEqual(['review']);
    expect(pluginNode(filtered[0]).data.inputs.style).toBe('简洁');
    expect(pluginNode(filtered[1]).data.inputs.style).toBe('详细');
    expect(pluginNode(filtered[1]).key).toBe('plugin:media.demo:brief');
    expect(entry.actions).toHaveLength(2);
  });
});
