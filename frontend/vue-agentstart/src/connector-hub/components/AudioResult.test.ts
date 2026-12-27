import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import AudioResult from './AudioResult.vue';

it('试听与下载使用独立的临时地址，转写结果不展示音频控件', async () => {
  const artifactUrl = vi.fn(
    async (id: string, download: boolean) =>
      '/api/content/' + id + (download ? '?download' : '?preview'),
  );
  const wrapper = mount(AudioResult, {
    props: {
      client: { connectors: { artifactUrl } } as any,
      data: { files: [{ artifactId: '123', kind: 'audio' }] },
    },
  });
  await flushPromises();
  expect(wrapper.get('audio').attributes('src')).toBe('/api/content/123?preview');
  expect(wrapper.get('a').attributes('href')).toBe('/api/content/123?download');
  await wrapper.setProps({ data: { files: [{ artifactId: '456', kind: 'document' }] } });
  await flushPromises();
  expect(wrapper.find('audio').exists()).toBe(false);
  expect(wrapper.get('a').attributes('href')).toBe('/api/content/456?download');
  expect(artifactUrl).toHaveBeenCalledTimes(3);
  wrapper.unmount();
});
