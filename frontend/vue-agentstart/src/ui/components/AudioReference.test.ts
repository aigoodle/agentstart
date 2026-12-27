import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import { AgentStartClientKey } from '../../client/vue';
import JsonSchemaForm from './JsonSchemaForm.vue';
import { modelTypeOf } from '../../agent-flow/workflow/utils/invocation';

function audioForm(uploadAudio: (file: File) => Promise<unknown>) {
  return mount(JsonSchemaForm, {
    props: {
      modelValue: { audio: '123', language: 'zh-CN' },
      schema: { type: 'object', properties: { audio: { title: '音频' } } },
      uiSchema: { fields: { audio: { widget: 'audio-reference' } } },
    },
    global: { provide: { [AgentStartClientKey]: { connectors: { uploadAudio } } } },
  });
}

describe('音频参数', () => {
  it('只把成果 ID 写入节点，保留其他参数', async () => {
    const upload = vi.fn().mockResolvedValue({ artifactId: '456', url: 'private' });
    const wrapper = audioForm(upload);
    const file = new File(['test'], 'voice.wav');
    const picker = wrapper.get('input[type=file]');
    Object.defineProperty(picker.element, 'files', { value: [file] });
    await picker.trigger('change');
    await flushPromises();
    expect(upload).toHaveBeenCalledWith(file);
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({
      audio: '456',
      language: 'zh-CN',
    });
    expect(wrapper.text()).toContain('voice.wav');
    wrapper.unmount();
  });

  it('上传失败时保留现有输入', async () => {
    const upload = vi.fn().mockRejectedValue(new Error('文件无效'));
    const wrapper = audioForm(upload);
    const picker = wrapper.get('input[type=file]');
    Object.defineProperty(picker.element, 'files', { value: [new File(['bad'], 'bad.wav')] });
    await picker.trigger('change');
    await flushPromises();
    expect(wrapper.get('[role=alert]').text()).toBe('文件无效');
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();
    wrapper.unmount();
  });

  it.each([
    ['synthesize', 'TTS'],
    ['transcribe', 'SPEECH2TEXT'],
  ])('为 %s 绑定正确的开始节点模型类别', (actionId, type) => {
    const data = { provider: 'plugin', connectorId: 'media.audio', actionId };
    expect(modelTypeOf({ type: 'CONNECTOR', data })).toBe(type);
  });
});
