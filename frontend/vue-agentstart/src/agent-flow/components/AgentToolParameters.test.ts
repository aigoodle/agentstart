import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../client/vue';
import { Modal } from '../../ui/components/Modal';
import JsonSchemaForm from '../../ui/components/JsonSchemaForm.vue';
import AgentToolParameters from './AgentToolParameters.vue';

const schema = { type: 'object', required: ['prompt'], additionalProperties: false, properties: {
  prompt: { type: 'string', title: '提示词' }, model: { type: 'object', title: '图片模型' },
  size: { type: 'string', title: '尺寸', default: '2K' }, watermark: { type: 'boolean', title: '水印', default: true },
} };
function editor(parameters: Record<string, unknown> = {}, resultPresentation?: { format: 'DEFAULT' | 'IMAGE_PREVIEW'; instructions?: string }) {
  return mount(AgentToolParameters, {
    props: { tool: { name: 'image', inputSchema: schema, presetParameters: parameters, resultPresentation }, nodeId: 'agent' },
    global: {
      provide: { [AgentStartClientKey as symbol]: { tools: { list: vi.fn().mockResolvedValue([
        { name: 'image', inputSchema: schema, uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'IMAGE' } } } },
      ]) } } },
      stubs: { AsModal: { props: { centered: Boolean }, template: '<div><slot /><slot name="footer" /></div>' }, JsonSchemaForm: true },
    },
  });
}

describe('Agent tool parameter presets', () => {
  it('shows all configurable fields in a centered modal and allows prompt references', async () => {
    const wrapper = editor({ watermark: false });
    await flushPromises();
    expect(wrapper.getComponent(Modal).props('centered')).toBe(true);
    expect(wrapper.text()).toContain('图片预览（HTML 组件）');
    expect(wrapper.find('[role="switch"]').exists()).toBe(false);
    const form = wrapper.getComponent(JsonSchemaForm);
    expect(form.props('presetMode')).toBe(true);
    expect(form.props('modelValue')).toEqual({ watermark: false });
    expect((form.props('schema') as any).required).toEqual([]);
    expect(Object.keys((form.props('schema') as any).properties)).toEqual(['prompt', 'model', 'size', 'watermark']);
    expect(form.props('uiSchema')).toMatchObject({ fields: { model: { widget: 'model-selector', modelType: 'IMAGE' } } });
    expect(wrapper.text()).toContain('预设参考，按任务生成');
    await wrapper.get('#tool-result-format').setValue('IMAGE_PREVIEW');
    await wrapper.get('#tool-result-instructions').setValue('先展示图片，再说明尺寸');
    form.vm.$emit('update:modelValue', { prompt: 'old fixed prompt', watermark: false, seed: 0, size: '', model: { modelId: 'fixed' }, empty: {} });
    await flushPromises();
    await wrapper.findAll('button').find(button => button.text() === '保存参数')!.trigger('click');
    expect(wrapper.emitted('save')?.[0]?.[1]).toEqual({ format: 'IMAGE_PREVIEW', instructions: '先展示图片，再说明尺寸' });
    expect(wrapper.emitted('save')?.[0]?.[0]).toEqual({ prompt: 'old fixed prompt', watermark: false, seed: 0, model: { modelId: 'fixed' } });
    wrapper.unmount();
  });

  it('retains prompt references on save and does not change the original on cancel', async () => {
    const original = { prompt: 'legacy prompt', size: '2K', model: { modelId: 'original' } };
    const wrapper = editor(original);
    await flushPromises();
    await wrapper.findAll('button').find(button => button.text() === '取消')!.trigger('click');
    expect(wrapper.emitted('save')).toBeUndefined();
    expect(original.prompt).toBe('legacy prompt');
    await wrapper.findAll('button').find(button => button.text() === '保存参数')!.trigger('click');
    expect(wrapper.emitted('save')?.[0]?.[0]).toEqual(original);
    wrapper.unmount();
  });
  it('restores output guidance and allows disabling it without changing plugin presets', async () => {
    const wrapper = editor({ size: '2K' }, { format: 'IMAGE_PREVIEW', instructions: '先展示图片' });
    await flushPromises();
    expect((wrapper.get('#tool-result-format').element as HTMLSelectElement).value).toBe('IMAGE_PREVIEW');
    expect((wrapper.get('#tool-result-instructions').element as HTMLTextAreaElement).value).toBe('先展示图片');
    await wrapper.get('#tool-result-format').setValue('DEFAULT');
    await wrapper.get('#tool-result-instructions').setValue('');
    await wrapper.findAll('button').find(button => button.text() === '保存参数')!.trigger('click');
    expect(wrapper.emitted('save')?.[0]).toEqual([{ size: '2K' }, undefined]);
    wrapper.unmount();
  });

});
