import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../client/vue';
import PluginManagerApp from './PluginManagerApp.vue';
import ConnectorConnectionModal from '../connector-hub/components/ConnectorConnectionModal.vue';
const definition = { key: { provider: 'plugin', connectorId: 'media.image' }, name: '图片生成',
  actions: [{ id: 'generate', name: '生成图片' }] };
const installation = { id: 'tenant-config', provider: 'plugin', connectorId: 'media.image' };

describe('global code plugin management', () => {
  it('allows testing without tenant records and creates a tenant config container when configuring', async () => {
    const synchronize = vi.fn(async () => [{ ...installation, enabled: false }]);
    const wrapper = mount(PluginManagerApp, { props: { tenantId: 'tenant-a' }, global: {
      provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [definition], listInstallations: async () => [], listConnections: async () => [], synchronize,
      } } }, stubs: { ConnectorConnectionModal: true, ConnectorActionTestDrawer: true },
    } });
    await flushPromises();
    expect(wrapper.text()).toContain('全租户可用');
    const test = wrapper.findAll('button').find(button => button.text() === '试运行')!;
    expect(test.attributes('disabled')).toBeUndefined();
    expect(synchronize).not.toHaveBeenCalled();
    await wrapper.findAll('button').find(button => button.text() === '立即配置')!.trigger('click');
    await flushPromises();
    expect(synchronize).toHaveBeenCalledWith('tenant-a');
    expect(wrapper.findComponent(ConnectorConnectionModal).props()).toMatchObject({
      open: true, tenantId: 'tenant-a', installation: { id: installation.id, enabled: false },
    });
    expect(wrapper.findAll('button').some(button => ['启用', '停用'].includes(button.text()))).toBe(false);
    wrapper.unmount();
  });
});

describe('OCR tenant connections', () => {
  it('supports adding, editing and selecting one of multiple configurations', async () => {
    const ocr = { key: { provider: 'plugin', connectorId: 'vision.ocr' }, name: 'OCR 文字识别',
      actions: [{ id: 'recognize', name: '文字识别', metadata: { useDefaultConnection: true } }] };
    let chosen = '';
    const listConnections = vi.fn(async () => ['自管服务', '云服务'].map((name, i) => ({
      id: String(i + 1), name, installationId: 'ocr', tenantId: 'tenant', status: 'CONFIGURED',
      credentialsConfigured: i > 0, defaultConnection: String(i + 1) === chosen,
    })));
    const setDefaultConnection = vi.fn(async (id: string) => { chosen = id; });
    const wrapper = mount(PluginManagerApp, { props: { tenantId: 'tenant' }, global: {
      provide: { [AgentStartClientKey as symbol]: { connectors: {
        list: async () => [ocr], listInstallations: async () => [{ id: 'ocr', ...ocr.key }],
        listConnections, setDefaultConnection,
      } } }, stubs: { ConnectorConnectionModal: true, ConnectorActionTestDrawer: true },
    } });
    await flushPromises();
    const buttons = (text: string) => wrapper.findAll('button').filter(b => b.text() === text);
    expect(wrapper.text()).toContain('请设置可用的默认配置');
    await buttons('设为默认')[1].trigger('click');
    await flushPromises();
    expect(setDefaultConnection).toHaveBeenCalledWith('2');
    expect(wrapper.text()).toContain('默认 · 云服务');
    await buttons('编辑')[0].trigger('click');
    await flushPromises();
    const modal = wrapper.findComponent(ConnectorConnectionModal);
    expect(modal.props('connection')?.id).toBe('1');
    modal.vm.$emit('update:open', false);
    await buttons('新增配置')[0].trigger('click');
    await flushPromises();
    expect(modal.props('connection')).toBeUndefined();
    wrapper.unmount();
  });
});
