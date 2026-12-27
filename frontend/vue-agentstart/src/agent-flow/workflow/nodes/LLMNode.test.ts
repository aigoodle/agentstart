import { mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import LLMNode from './LLMNode.vue';

function card(data: Record<string, unknown>) {
  return mount(LLMNode, {
    props: { id: 'llm', data },
    global: { stubs: { NodeHandle: true, Icon: true } },
  });
}

describe('LLM 节点显示已配置的生成参数', () => {
  it('优先展示选择器参数，切换配置时正确区分零值和关闭', async () => {
    const data = {
      model: { completionParams: { temperature: 0.1, max_tokens: 512, enable_thinking: false } },
      config: { temperature: 0.7, max_tokens: 1000, enable_thinking: true },
    };
    const wrapper = card(data);
    const metrics = () => wrapper.findAll('.wf-node-metric-value').map(item => item.text());
    expect(metrics()).toEqual(['0.1', '512', '关']);
    await wrapper.setProps({ data: { ...data, model: { completionParams: { temperature: 0, maxTokens: 128, thinkingMode: 'enabled' } } } });
    expect(metrics()).toEqual(['0', '128', '开']);
    wrapper.unmount();
  });

  it('兼容旧参数，未指定或无法识别的思考模式不推断开关', async () => {
    const wrapper = card({ config: { temperature: 0.4, max_tokens: 2048 } });
    expect(wrapper.text()).toContain('0.4');
    expect(wrapper.text()).toContain('2048');
    expect(wrapper.text()).not.toContain('思考模式');
    await wrapper.setProps({ data: { temperature: 0.8, max_tokens: 100, model: { completionParams: { thinking_mode: 'auto' } } } });
    expect(wrapper.text()).toContain('0.8');
    expect(wrapper.text()).toContain('100');
    expect(wrapper.text()).not.toContain('思考模式');
    wrapper.unmount();
  });
});
