import { mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import JsonSchemaForm from './JsonSchemaForm.vue';

describe('JsonSchemaForm', () => {
  it('renders a capability-filtered model selector and emits the selected model object', async () => {
    const wrapper = mount(JsonSchemaForm, {
      props: {
        schema: { type: 'object', properties: { model: { type: 'object' } } },
        uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'VIDEO' } } },
      },
      global: { stubs: { ModelPickerPopover: { name: 'ModelPickerPopover', props: ['modelType'], template: '<button>{{ modelType }}</button>' } } },
    });
    const picker = wrapper.findComponent({ name: 'ModelPickerPopover' });
    expect(picker.props('modelType')).toBe('VIDEO');
    const selected = { modelId: 'video-model', providerName: 'qwen', modelName: 'wan2.6-t2v' };
    picker.vm.$emit('update:modelValue', selected);
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ model: selected });
  });
  it('renders schema fields and emits typed values', async () => {
    const wrapper = mount(JsonSchemaForm, { props: { schema: JSON.stringify({ type: 'object', properties: { retries: { type: 'integer', title: '重试次数' } } }) } });
    expect(wrapper.text()).toContain('重试次数');
    await wrapper.get('input[type="number"]').setValue('3');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ retries: 3 });
  });

  it('masks only fields explicitly marked write-only', () => {
    const wrapper = mount(JsonSchemaForm, {
      props: {
        schema: {
          type: 'object',
          properties: {
            appId: { type: 'string', title: 'App ID' },
            clientSecret: { type: 'string', title: 'Client Secret', writeOnly: true },
          },
        },
      },
    });
    const inputs = wrapper.findAll('input');
    expect(inputs[0]?.attributes('type')).toBe('text');
    expect(inputs[1]?.attributes('type')).toBe('password');
  });

  it('does not force workflow users to edit raw JSON when no fields are declared', () => {
    const wrapper = mount(JsonSchemaForm, {
      props: {
        schema: JSON.stringify({ type: 'object', additionalProperties: true }),
        allowAdvanced: false,
        emptyText: '连接器未声明字段',
      },
    });
    expect(wrapper.text()).toContain('连接器未声明字段');
    expect(wrapper.find('textarea').exists()).toBe(false);
  });
  it('shows schema defaults while preserving explicit false', () => {
    const wrapper = mount(JsonSchemaForm, { props: {
      layout: 'horizontal', modelValue: { ssl: false },
      schema: { type: 'object', properties: {
        port: { type: 'integer', default: 465 }, ssl: { type: 'boolean', default: true },
      } },
    } });
    expect((wrapper.get('input[type="number"]').element as HTMLInputElement).value).toBe('465');
    expect((wrapper.get('input[type="checkbox"]').element as HTMLInputElement).checked).toBe(false);
  });

});


describe('plugin node schema widgets', () => {
  it('renders the image model picker, prompt and conditional reference input', async () => {
    const wrapper = mount(JsonSchemaForm, {
      props: { nodeId: 'image-node', conversationImages: true, modelValue: { mode: 'TEXT_TO_IMAGE' },
        schema: { type: 'object', properties: { mode: { type: 'string', enum: ['TEXT_TO_IMAGE', 'IMAGE_TO_IMAGE'] }, model: { type: 'object' }, prompt: { type: 'string' }, referenceImages: {} } },
        uiSchema: { fields: { mode: { enumLabels: { TEXT_TO_IMAGE: '文生图', IMAGE_TO_IMAGE: '图生图' } }, model: { widget: 'model-selector', modelType: 'IMAGE' },
          prompt: { widget: 'prompt' }, referenceImages: { widget: 'file-reference', showIf: { mode: ['IMAGE_TO_IMAGE'] } } } },
      },
      global: { stubs: {
        ModelPickerPopover: { name: 'ModelPickerPopover', props: ['modelType'], template: '<div />' },
        PromptEditor: { name: 'PromptEditor', template: '<div />' },
        VarInsertField: { name: 'VarInsertField', template: '<div />' },
        VarSelectField: { name: 'VarSelectField', props: ['imageReferences'], template: '<div />' },
      } },
    });
    expect(wrapper.text()).toContain('文生图');
    expect(wrapper.text()).toContain('图生图');
    expect(wrapper.findComponent({ name: 'ModelPickerPopover' }).props('modelType')).toBe('IMAGE');
    expect(wrapper.findComponent({ name: 'PromptEditor' }).exists()).toBe(true);
    expect(wrapper.findComponent({ name: 'VarSelectField' }).exists()).toBe(false);
    await wrapper.setProps({ modelValue: { mode: 'IMAGE_TO_IMAGE' } });
    const reference = wrapper.findComponent({ name: 'VarSelectField' });
    expect(reference.props('imageReferences')).toBe(true);
    reference.vm.$emit('update:modelValue', '{{#sys.history_generated_image#}}');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ referenceImages: '{{#sys.history_generated_image#}}' });
  });
});


describe('optional plugin model selection', () => {
  it('clears the node override so execution can use the plugin default', async () => {
    const wrapper = mount(JsonSchemaForm, { props: {
      modelValue: { model: { modelId: 'node-image' } },
      schema: { type: 'object', properties: { model: { type: 'object' } } },
      uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'IMAGE', clearLabel: '使用插件默认模型' } } },
    }, global: { stubs: { ModelPickerPopover: true } } });
    const clear = wrapper.findAll('button').find(button => button.text() === '使用插件默认模型');
    await clear!.trigger('click');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ model: {} });
  });
});


describe('optional Agent preset fields', () => {
  it('keeps defaults unbound and distinguishes false from an unset boolean', async () => {
    const wrapper = mount(JsonSchemaForm, { props: {
      presetMode: true, modelValue: {}, allowAdvanced: false,
      schema: { type: 'object', properties: { size: { type: 'integer', default: 2 }, watermark: { type: 'boolean', default: true } } },
    } });
    expect((wrapper.get('input[type="number"]').element as HTMLInputElement).value).toBe('');
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false);
    const select = wrapper.get('select');
    await select.setValue('false');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ watermark: false });
    await select.setValue('');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({});
    await wrapper.get('input[type="number"]').setValue('0');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ size: 0 });
    await wrapper.get('input[type="number"]').setValue('');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({});
    wrapper.unmount();
  });
});


describe('Agent reference model selection', () => {
  it('describes model references without promising a fixed override', async () => {
    const wrapper = mount(JsonSchemaForm, { props: {
      presetMode: true, modelValue: { model: { modelId: 'reference' } },
      schema: { type: 'object', properties: { model: { type: 'object', description: '节点选择优先。' } } },
      uiSchema: { fields: { model: { widget: 'model-selector', modelType: 'IMAGE', clearLabel: '使用插件默认模型' } } },
    }, global: { stubs: { ModelPickerPopover: true } } });
    expect(wrapper.text()).toContain('作为 Agent 选择模型时的参考');
    expect(wrapper.text()).not.toContain('节点选择优先');
    await wrapper.findAll('button').find(button => button.text() === '清除模型预设')!.trigger('click');
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ model: {} });
    wrapper.unmount();
  });
});
