import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { describe, expect, it, vi } from 'vitest';
import NodeConfigCard from './NodeConfigCard.vue';
import nodeCardForm from './utils/node_card_form';

function openPanel(type: string) {
  const node = {
    id: 'node-1',
    type,
    data: { ...structuredClone(nodeCardForm[type]), label: '请求数据', description: '' },
  };
  const wrapper = mount(NodeConfigCard, {
    props: { selectNode: node },
    global: { plugins: [createPinia()] },
    attachTo: document.body,
  });
  return { wrapper, node };
}

describe('node configuration panel', () => {
  it('edits the name and description without changing the selected node directly', async () => {
    const { wrapper, node } = openPanel('HTTP_REQUEST');
    try {
      expect(wrapper.classes()).not.toContain('hud-panel');
      await new Promise(resolve => setTimeout(resolve, 0));
      await wrapper.get('input[aria-label="节点名称"]').setValue('查询订单');
      await wrapper.get('input[aria-label="节点描述"]').setValue('按编号查询');
      expect(node.data.label).toBe('请求数据');
      expect(wrapper.emitted('dataChange')?.at(-1)?.[0]).toMatchObject({
        nodeId: node.id, data: { label: '查询订单', description: '按编号查询', method: 'GET' },
      });
      await wrapper.get('button[aria-label="关闭节点配置"]').trigger('click');
      expect(wrapper.emitted('onClose')).toEqual([[false]]);
    } finally {
      wrapper.unmount();
    }
  });

  it('sends the selected menu action with the current node id', async () => {
    const { wrapper, node } = openPanel('SERVICE_API');
    try {
      await wrapper.get('button[aria-label="更多操作"]').trigger('keydown', { key: 'Enter' });
      await flushPromises();
      const item = Array.from(document.querySelectorAll<HTMLElement>('.wf-config-menu [role="menuitem"]'))
        .find(element => element.textContent?.includes('创建副本'));
      expect(item).toBeDefined();
      item!.click();
      await vi.waitFor(() => expect(wrapper.emitted('duplicateNode')).toEqual([[node.id]]));
    } finally {
      wrapper.unmount();
    }
  });

  it.each(['HTTP_REQUEST', 'SERVICE_API'])('keeps request settings editable for %s', async type => {
    const { wrapper } = openPanel(type);
    try {
      await new Promise(resolve => setTimeout(resolve, 0));
      await wrapper.get('input[aria-label="请求地址"]').setValue('/orders');
      await wrapper.get('input[aria-label="请求超时（秒）"]').setValue('125');
      const retries = wrapper.find('input[aria-label="重试次数"]');
      expect(retries.exists()).toBe(type === 'HTTP_REQUEST');
      if (retries.exists()) await retries.setValue('3');
      expect(wrapper.emitted('dataChange')?.at(-1)?.[0]).toMatchObject({
        data: { url: '/orders', timeoutSeconds: 125, ...(type === 'HTTP_REQUEST' ? { maxRetries: 3 } : {}) },
      });
    } finally {
      wrapper.unmount();
    }
  });
});
