import { flushPromises, mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import type { SkillsNamespace, SkillEntity } from '../client';
import SkillPackageDialog from './SkillPackageDialog.vue';

const target: SkillEntity = {
  id: 'example',
  name: '报表',
  code: 'report',
  status: 'PUBLISHED',
  version: 3,
  instructions: '只读指令',
  packageHash: 'abc',
};

function dialog(version: number, sandboxAvailable: boolean) {
  const execute = vi.fn().mockResolvedValue({ success: true, stdout: '<b>ok</b>', stderr: '' });
  const review = vi.fn().mockResolvedValue({ version, sandboxAvailable, script: 'print(input())' });
  const wrapper = mount(SkillPackageDialog, {
    props: { skills: { review, execute } as unknown as SkillsNamespace },
    global: {
      stubs: {
        AsModal: { template: '<div><slot/><slot name="footer"/></div>' },
        AsButton: { template: '<button><slot/></button>' },
      },
    },
  });
  wrapper.vm.show(target);
  return { wrapper, execute };
}

describe('技能包管理', () => {
  it('版本不一致时阻止运行并请求刷新', async () => {
    const { wrapper } = dialog(4, true);
    await flushPromises();
    expect(wrapper.emitted('changed')).toBeTruthy();
    expect(wrapper.text()).toContain('版本已变化');
    expect(wrapper.text()).not.toContain('沙箱运行');
  });
  it('未启用沙箱时仍然允许审阅代码', async () => {
    const { wrapper } = dialog(3, false);
    await flushPromises();
    expect(wrapper.text()).toContain('print(input())');
    expect(wrapper.text()).toContain('未配置沙箱');
    expect(wrapper.text()).not.toContain('沙箱运行');
  });
  it('只提交审核版本及标准输入，并转义结果', async () => {
    const { wrapper, execute } = dialog(3, true);
    await flushPromises();
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('沙箱运行'))!
      .trigger('click');
    await flushPromises();
    expect(execute).toHaveBeenCalledWith('example', 3, '');
    expect(wrapper.text()).toContain('<b>ok</b>');
    expect(wrapper.find('b').exists()).toBe(false);
  });
});
