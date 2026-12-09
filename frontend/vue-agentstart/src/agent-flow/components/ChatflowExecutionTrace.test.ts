import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';
import { expect, it } from 'vitest';
import ChatflowExecutionTrace from './ChatflowExecutionTrace.vue';

it('shows backend video progress until the workflow finishes', async () => {
  const wrapper = mount(ChatflowExecutionTrace);
  wrapper.vm.receive({ name: 'workflow:trace', data: { event: 'node_progress', data: {
    status: 'RUNNING', task_id: 'video-123', message: '视频生成中',
  } } });
  await nextTick();
  expect(wrapper.text()).toContain('视频生成中');
  expect(wrapper.text()).toContain('video-123');
  wrapper.vm.receive({ name: 'workflow:trace', data: { event: 'workflow_finished', data: { status: 'FAILED' } } });
  await nextTick();
  expect(wrapper.text()).toContain('执行失败');
  expect(wrapper.text()).not.toContain('video-123');
  wrapper.unmount();
});
