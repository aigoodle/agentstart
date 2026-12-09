import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import ConnectorConnectionModal from './ConnectorConnectionModal.vue';
import ModelPickerPopover from '../../model-provider-hub/components/ModelPickerPopover.vue';

describe('plugin default model configuration', () => {
  it.each(['IMAGE', 'VIDEO'])('loads, saves, and clears a %s default model through the same configuration form', async type => {
    const selected = { providerName: 'qwen', modelName: type === 'VIDEO' ? 'wan2.6-t2v' : 'qwen-image-2.0', modelType: type };
    const getModelConfiguration = vi.fn(async () => ({ defaultModel: selected }));
    const saveConnection = vi.fn(async () => ({}));
    const wrapper = mount(ConnectorConnectionModal, { props: { open: true,
      client: { connectors: { getModelConfiguration, saveConnection } } as any, tenantId: 'tenant-a',
      connector: { key: { provider: 'plugin', connectorId: `media.${type.toLowerCase()}` }, name: '生成插件', actions: [],
        configurationSchema: JSON.stringify({ type: 'object', properties: { defaultModel: { type: 'object', title: '默认模型' } } }),
        metadata: { configurationUiSchema: { fields: { defaultModel: {
          widget: 'model-selector', modelType: type, modelTypes: [type], clearLabel: '清除默认模型',
        } } } },
      }, installation: { id: 'tenant-config', tenantId: 'tenant-a', provider: 'plugin', connectorId: 'plugin', enabled: false },
      connection: { id: 'saved', tenantId: 'tenant-a', installationId: 'tenant-config', name: '默认生成配置', status: 'CONFIGURED', credentialsConfigured: false },
    }, global: { stubs: { AsModal: { template: '<div><slot /><slot name="footer" /></div>' }, ModelPickerPopover: true } } });
    await flushPromises();
    expect(getModelConfiguration).toHaveBeenCalledWith('saved');
    expect(wrapper.findComponent(ModelPickerPopover).props()).toMatchObject({ modelType: type, modelTypes: [type], modelValue: selected });
    expect(wrapper.text()).not.toContain('已保存的密码');
    await wrapper.get('.ccm-btn-primary').trigger('click');
    await flushPromises();
    expect(saveConnection).toHaveBeenLastCalledWith(expect.objectContaining({ installationId: 'tenant-config', tenantId: 'tenant-a', config: { defaultModel: selected }, credentials: undefined }));
    await wrapper.findAll('button').find(button => button.text() === '清除默认模型')!.trigger('click');
    await wrapper.get('.ccm-btn-primary').trigger('click');
    await flushPromises();
    expect(saveConnection).toHaveBeenLastCalledWith(expect.objectContaining({ config: { defaultModel: {} } }));
    wrapper.unmount();
  });
});
