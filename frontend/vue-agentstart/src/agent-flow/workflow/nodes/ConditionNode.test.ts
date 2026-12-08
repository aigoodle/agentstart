import { mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { describe, expect, it, vi } from 'vitest';
import ConditionNode from './ConditionNode.vue';

vi.mock('@vue-flow/core', () => ({ useVueFlow: () => ({ updateNodeInternals: vi.fn() }) }));

describe('If/Else branch connections', () => {
  it('keeps an explicit ELSE output alongside cases and after all cases are removed', async () => {
    const wrapper = mount(ConditionNode, {
      props: { id: 'route', data: { label: '判断', cases: [{ id: 'case-1', conditions: [] }] } },
      global: { plugins: [createPinia()], stubs: { Icon: true, NodeHandle: true } },
    });
    const sources = () => wrapper.findAllComponents({ name: 'NodeHandle' }).filter(handle => handle.props('type') === 'source');
    expect(sources().map(handle => handle.props('handleId'))).toEqual(['case-1', 'false']);
    const fallback = sources()[1];
    fallback.vm.$emit('connection-plus-click', null, 'route', 'false');
    expect(wrapper.emitted('connection-plus-click')?.[0]).toEqual([null, 'route', 'false']);
    await wrapper.setProps({ data: { label: '判断', cases: [] } });
    expect(sources().map(handle => handle.props('handleId'))).toEqual(['false']);
    wrapper.unmount();
  });
});
