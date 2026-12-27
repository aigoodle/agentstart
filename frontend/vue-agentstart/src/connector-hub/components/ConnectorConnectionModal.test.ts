import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import ConnectorConnectionModal from './ConnectorConnectionModal.vue';
import ModelPickerPopover from '../../model-provider-hub/components/ModelPickerPopover.vue';

describe('plugin default model configuration', () => {
  it('keeps the transcription model when clearing the speech synthesis default', async () => {
    const ttsModel = { providerName: 'azure-speech', modelName: 'azure-neural-tts', modelType: 'TTS' };
    const sttModel = { providerName: 'openai', modelName: 'whisper-1', modelType: 'SPEECH2TEXT' };
    const getModelConfiguration = vi.fn(async () => ({ ttsModel, sttModel }));
    const saveConnection = vi.fn();
    const wrapper = mount(ConnectorConnectionModal, {
      props: {
        open: true, tenantId: 'tenant-a',
        client: { connectors: { getModelConfiguration, saveConnection } } as any,
        connector: {
          key: { provider: 'plugin', connectorId: 'media.audio' }, name: '语音', actions: [],
          configurationSchema: JSON.stringify({
            type: 'object', properties: { ttsModel: { type: 'object' }, sttModel: { type: 'object' } },
          }),
          metadata: { configurationUiSchema: { fields: {
            ttsModel: { widget: 'model-selector', modelType: 'TTS', clearLabel: '清除合成模型' },
            sttModel: { widget: 'model-selector', modelType: 'SPEECH2TEXT', clearLabel: '清除识别模型' },
          } } },
        },
        installation: { id: 'cfg', tenantId: 'tenant-a', provider: 'plugin', connectorId: 'media.audio', enabled: true },
        connection: { id: 'saved', tenantId: 'tenant-a', installationId: 'cfg', name: '语音',
          status: 'CONFIGURED', credentialsConfigured: false },
      },
      global: { stubs: { AsModal: { template: '<div><slot /><slot name="footer" /></div>' }, ModelPickerPopover: true } },
    });
    await flushPromises();
    expect(wrapper.findAllComponents(ModelPickerPopover).map(item => item.props('modelValue')))
      .toEqual([ttsModel, sttModel]);
    await wrapper.findAll('button').find(button => button.text() === '清除合成模型')!.trigger('click');
    await wrapper.get('.ccm-btn-primary').trigger('click');
    expect(saveConnection).toHaveBeenCalledWith(expect.objectContaining({ config: { ttsModel: {}, sttModel } }));
    wrapper.unmount();
  });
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

describe('OCR service configuration', () => {
  it('loads only the saved endpoint and never moves a stored token to another service', async () => {
    const endpoint = 'https://cloud.example/ocr';
    const getPublicConfiguration = vi.fn(async () => ({ endpoint }));
    const saveConnection = vi.fn(async () => ({}));
    const key = { provider: 'plugin', connectorId: 'vision.ocr' };
    const wrapper = mount(ConnectorConnectionModal, { props: { open: true,
      client: { connectors: { getPublicConfiguration, saveConnection } } as any, tenantId: 'tenant-a',
      connector: { key, name: 'OCR 文字识别', actions: [],
        configurationSchema: JSON.stringify({ type: 'object', properties: {
          endpoint: { type: 'string', title: '服务地址' }, token: { type: 'string', format: 'password', writeOnly: true },
        } }),
      }, installation: { id: 'tenant-config', tenantId: 'tenant-a', ...key, enabled: true },
      connection: { id: 'saved', tenantId: 'tenant-a', installationId: 'tenant-config', name: '云服务', status: 'CONFIGURED', credentialsConfigured: true },
    }, global: { stubs: { AsModal: { template: '<div><slot /><slot name="footer" /></div>' } } } });
    await flushPromises();
    expect(getPublicConfiguration).toHaveBeenCalledWith('saved');
    const password = wrapper.get('input[type="password"]');
    const address = wrapper.get('[aria-label="服务地址"] input');
    expect((password.element as HTMLInputElement).value).toBe('');
    expect((address.element as HTMLInputElement).value).toBe(endpoint);
    const save = async () => {
      await wrapper.get('.ccm-btn-primary').trigger('click');
      await flushPromises();
    };
    await save();
    expect(saveConnection).toHaveBeenLastCalledWith(expect.objectContaining({ config: { endpoint }, credentials: undefined }));
    const local = 'http://127.0.0.1:8866/ocr';
    await address.setValue(local);
    await save();
    expect(saveConnection).toHaveBeenLastCalledWith(expect.objectContaining({ config: { endpoint: local }, credentials: {} }));
    await password.setValue('new-token');
    await save();
    expect(saveConnection).toHaveBeenLastCalledWith(expect.objectContaining({
      config: { endpoint: local }, credentials: { token: 'new-token' },
    }));
    wrapper.unmount();
  });
});
