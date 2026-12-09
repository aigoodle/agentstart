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
