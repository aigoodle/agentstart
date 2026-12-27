import { DOMWrapper, flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import JsonSchemaForm from './JsonSchemaForm.vue';
import type { DefaultModelType } from '../../model-provider-hub/types';

const grouped = Object.fromEntries(['VISION', 'IMAGE', 'VIDEO', 'TTS', 'SPEECH2TEXT'].map(type => [type, [{
  id: 'provider', provider: 'provider', label: '测试供应商', modelList: [{
    id: type, providerName: 'provider', modelName: `${type}-model`, modelType: type === 'VISION' ? 'LLM' : type,
    features: type === 'VISION' ? ['VISION'] : [],
  }],
}]]));
let wrapper: ReturnType<typeof mount> | undefined;
afterEach(() => { wrapper?.unmount(); wrapper = undefined; vi.unstubAllGlobals(); });

function form(type: DefaultModelType = 'IMAGE', modelTypes?: DefaultModelType[], catalog = grouped) {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ code: 'ok', data: catalog }), {
    status: 200, headers: { 'Content-Type': 'application/json' },
  })));
  wrapper = mount(JsonSchemaForm, { attachTo: document.body,
    props: { nodeId: 'image', schema: { type: 'object', properties: { model: { type: 'object' }, prompt: { type: 'string' } } },
      uiSchema: { fields: { model: { widget: 'model-selector', modelType: type, modelTypes }, prompt: { widget: 'prompt' } } },
    }, global: { plugins: [createPinia()] },
  });
  return wrapper;
}

describe('compound workflow form interactions', () => {
  it.each(['VISION', 'IMAGE', 'VIDEO', 'TTS', 'SPEECH2TEXT'] as const)('keeps %s model selection open and emits the selected model', async type => {
    const wrapper = form(type);
    await flushPromises();
    const trigger = wrapper.get('.ph-mp-trigger');
    expect(trigger.element.closest('label')).toBeNull();
    (trigger.element as HTMLElement).click();
    await nextTick();
    const body = new DOMWrapper(document.body);
    expect(body.find('.ph-mp').exists()).toBe(true);
    (body.get('.gms-trigger').element as HTMLElement).click();
    await nextTick();
    await vi.waitFor(() => expect(body.text()).toContain(`${type}-model`));
    (body.get('.gms-item').element as HTMLElement).click();
    await flushPromises();
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ model: {
      modelName: `${type}-model`, modelType: type === 'VISION' ? 'LLM' : type,
    } });
  });

  it('restricts the image plugin selector to IMAGE even with a previously saved video model', async () => {
    const wrapper = form('IMAGE', ['IMAGE']);
    await wrapper.setProps({ modelValue: { model: { modelName: 'VIDEO-model', modelType: 'VIDEO' } } });
    await flushPromises();
    (wrapper.get('.ph-mp-trigger').element as HTMLElement).click();
    await nextTick();
    const body = new DOMWrapper(document.body);
    (body.get('.gms-trigger').element as HTMLElement).click();
    await vi.waitFor(() => expect(body.findAll('.gms-item')).toHaveLength(1));
    expect(body.get('.gms-item').text()).toContain('IMAGE-model');
    expect(body.get('.gms-item').text()).not.toContain('VIDEO-model');
    expect(body.get('.gms-item').text()).not.toContain('VISION-model');
    (body.get('.gms-item').element as HTMLElement).click();
    await flushPromises();
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ model: {
      modelName: 'IMAGE-model', modelType: 'IMAGE',
    } });
  });

  it('merges vision and video choices even when the image category is empty', async () => {
    const wrapper = form('IMAGE', ['VISION', 'IMAGE', 'VIDEO'], { ...grouped, IMAGE: [] });
    await flushPromises();
    (wrapper.get('.ph-mp-trigger').element as HTMLElement).click();
    await nextTick();
    const body = new DOMWrapper(document.body);
    (body.get('.gms-trigger').element as HTMLElement).click();
    await vi.waitFor(() => expect(body.findAll('.gms-item')).toHaveLength(2));
    expect(body.text()).toContain('VISION-model · 视觉');
    expect(body.text()).toContain('VIDEO-model · 视频');
    (body.findAll('.gms-item').find(item => item.text().includes('VIDEO-model'))!.element as HTMLElement).click();
    await flushPromises();
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ model: { modelName: 'VIDEO-model', modelType: 'VIDEO' } });
  });

  it('keeps equal model names in different categories separate and removes a stale model ID', async () => {
    const catalog = { ...grouped, IMAGE: [{ ...grouped.IMAGE[0], modelList: [
      { ...grouped.IMAGE[0].modelList[0], modelName: 'shared-name' },
    ] }], VIDEO: [{ ...grouped.VIDEO[0], modelList: [
      { ...grouped.VIDEO[0].modelList[0], modelName: 'shared-name' },
    ] }] };
    const wrapper = form('IMAGE', ['IMAGE', 'VIDEO', 'IMAGE'], catalog);
    await wrapper.setProps({ modelValue: { model: { modelId: 'old-id', modelName: 'old-model', modelType: 'IMAGE' } } });
    await flushPromises();
    (wrapper.get('.ph-mp-trigger').element as HTMLElement).click();
    await nextTick();
    const body = new DOMWrapper(document.body);
    (body.get('.gms-trigger').element as HTMLElement).click();
    await vi.waitFor(() => expect(body.findAll('.gms-item')).toHaveLength(2));
    (body.findAll('.gms-item').find(item => item.text().includes('视频'))!.element as HTMLElement).click();
    await flushPromises();
    const result = wrapper.emitted('update:modelValue')?.at(-1)?.[0] as any;
    expect(result.model).toMatchObject({ modelName: 'shared-name', modelType: 'VIDEO' });
    expect(result.model.modelId).toBeUndefined();
  });

  it('only opens prompt variables from the explicit variable button', async () => {
    const wrapper = form();
    await flushPromises();
    const editor = wrapper.get('.wf-pe-input');
    expect(editor.element.closest('label')).toBeNull();
    (editor.element as HTMLElement).focus();
    (editor.element as HTMLElement).click();
    editor.element.textContent = '/';
    const range = document.createRange();
    range.selectNodeContents(editor.element); range.collapse(false);
    const selection = window.getSelection()!; selection.removeAllRanges(); selection.addRange(range);
    await editor.trigger('input');
    await nextTick();
    const body = new DOMWrapper(document.body);
    expect(body.find('.wf-tag-panel').exists()).toBe(false);
    (wrapper.get('[title="插入变量"]').element as HTMLElement).click();
    await nextTick();
    expect(body.find('.wf-tag-panel').exists()).toBe(true);
  });
});
