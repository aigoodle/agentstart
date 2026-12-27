import { describe, expect, it, vi } from 'vitest';
import type { HttpCore } from './core';
import { createSkillsNamespace } from './skills';

describe('技能包客户端', () => {
  it('上传时携带目标版本，执行时不能从浏览器提交脚本', async () => {
    const upload = vi.fn();
    const request = vi.fn();
    const skills = createSkillsNamespace({ upload, request } as unknown as HttpCore);
    const file = new File(['test'], 'report.zip');
    await skills.upload(file);
    expect(upload.mock.calls[0][0]).toBe('/skills/upload');
    expect(upload.mock.calls[0][1].get('file')).toBe(file);
    await skills.upload(file, {
      id: 'item',
      version: 3,
      code: 'report',
      name: '报告',
      status: 'PUBLISHED',
      instructions: 'test',
    });
    expect(upload.mock.calls[1][0]).toBe('/skills/upload?id=item&version=3');
    await skills.execute('item', 3, 'hello');
    expect(request.mock.calls[0][0]).toBe('/skills/item/execute');
    expect(JSON.parse(request.mock.calls[0][1].body)).toEqual({ version: 3, stdin: 'hello' });
  });
});
