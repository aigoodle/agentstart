import { mount } from '@vue/test-utils';
import { defineComponent, nextTick } from 'vue';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { toast } from 'vue-sonner';
import Toaster from './Sonner.vue';

const SonnerStub = defineComponent({
  name: 'Sonner',
  props: ['theme', 'toastOptions', 'style', 'richColors'],
  template: '<div />',
});
const wrappers: ReturnType<typeof mount>[] = [];
function render(props = {}) {
  const wrapper = mount(Toaster, { props, global: { stubs: { Sonner: SonnerStub } } });
  wrappers.push(wrapper);
  return wrapper;
}
afterEach(() => {
  wrappers.splice(0).forEach(wrapper => wrapper.unmount());
  document.documentElement.classList.remove('dark');
  delete document.documentElement.dataset.theme;
});

describe('Sonner theme integration', () => {
  it('enables native semantic colors by default and allows opting out', async () => {
    const wrapper = render();
    const sonner = wrapper.findComponent(SonnerStub);
    expect(sonner.props('richColors')).toBe(true);
    expect(sonner.props('toastOptions').classes.description).toBe('');
    await wrapper.setProps({ richColors: false });
    expect(sonner.props('richColors')).toBe(false);
    expect(sonner.props('toastOptions').classes.description).toBe('!text-muted-foreground');
  });

  it('follows document theme changes after mounting', async () => {
    const wrapper = render();
    const sonner = wrapper.findComponent(SonnerStub);
    expect(sonner.props('theme')).toBe('light');
    document.documentElement.dataset.theme = 'dark';
    await new Promise(resolve => setTimeout(resolve, 0));
    await nextTick();
    expect(sonner.props('theme')).toBe('dark');
    delete document.documentElement.dataset.theme;
    document.documentElement.classList.add('dark');
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(sonner.props('theme')).toBe('dark');
    document.documentElement.classList.remove('dark');
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(sonner.props('theme')).toBe('light');
  });

  it('preserves explicit theme, toast options and custom classes', () => {
    document.documentElement.classList.add('dark');
    const wrapper = render({ theme: 'light', toastOptions: {
      duration: 8000, closeButtonAriaLabel: '关闭提示',
      classes: { closeButton: 'custom-close', title: 'custom-title' },
    } });
    const sonner = wrapper.findComponent(SonnerStub);
    expect(sonner.props('theme')).toBe('light');
    expect(sonner.props('toastOptions')).toMatchObject({
      duration: 8000, closeButtonAriaLabel: '关闭提示',
      classes: { closeButton: 'as-toast-close custom-close', title: 'custom-title' },
    });
    expect(sonner.props('style')).toMatchObject({ '--normal-text': 'var(--popover-foreground)' });
  });
});


describe('Sonner close interaction', () => {
  it('closes a real toast when clicking its SVG without starting a swipe', async () => {
    const wrapper = mount(Toaster, { props: { closeButton: true } });
    wrappers.push(wrapper);
    const id = toast.success('默认策略已保存', { duration: Infinity });
    await vi.waitFor(() => expect(wrapper.find('[data-close-button] svg').exists()).toBe(true));
    const icon = wrapper.find('[data-close-button] svg');
    const capture = vi.fn();
    Object.defineProperty(icon.element, 'setPointerCapture', { value: capture, configurable: true });
    await icon.trigger('pointerdown', { button: 0, pointerId: 1 });
    expect(capture).not.toHaveBeenCalled();
    expect(wrapper.find('[data-sonner-toast]').attributes('data-swiping')).toBe('false');
    await icon.trigger('pointerup');
    await icon.trigger('click');
    expect(wrapper.find('[data-sonner-toast]').attributes('data-removed')).toBe('true');
    await vi.waitFor(() => expect(wrapper.find('[data-sonner-toast]').exists()).toBe(false));
    toast.dismiss(id);
  });
});
