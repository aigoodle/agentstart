import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import ConnectorActionTestDrawer from './ConnectorActionTestDrawer.vue';

let wrapper: ReturnType<typeof mount> | undefined;
afterEach(() => { wrapper?.unmount(); vi.useRealTimers(); });

it('submits a video once and polls the same task until its final output is available', async () => {
  vi.useFakeTimers();
  const task = { pluginVersion: '1.0.0', task: { id: 'task', nextPollAt: new Date(Date.now() + 5000).toISOString() } };
  const execute = vi.fn(async () => ({ success: true, metadata: { executionId: 'execution', pluginTask: task } }));
  const queryTask = vi.fn(async () => ({ success: true, data: { videoUrl: 'https://media.example/wan.mp4', status: 'SUCCEEDED' } })).mockRejectedValueOnce(new Error('temporary query failure'));
  wrapper = mount(ConnectorActionTestDrawer, { props: { open: true, client: { connectors: { execute, queryTask } } as any,
    connector: { key: { provider: 'plugin', connectorId: 'media.video' }, actions: [], name: '视频生成' },
    action: { id: 'generate', name: '生成视频', inputSchema: '{}' },
  }, global: { stubs: { AsDrawer: { template: '<div><slot /></div>' }, JsonSchemaForm: true } } });
  await wrapper.get('.catd-run').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('等待生成和文件存储完成');
  await vi.advanceTimersByTimeAsync(5001);
  await flushPromises();
  expect(wrapper.text()).toContain('temporary query failure');
  await vi.advanceTimersByTimeAsync(1001);
  await flushPromises();
  expect(execute).toHaveBeenCalledTimes(1);
  expect(queryTask).toHaveBeenCalledWith('plugin', 'media.video', 'generate', {
    executionId: 'execution', arguments: {}, pluginTask: task,
  });
  expect(wrapper.text()).toContain('https://media.example/wan.mp4');
  expect(wrapper.get('.catd-run').attributes('disabled')).toBeUndefined();
});
