import { describe, expect, it } from 'vitest';
import { arrayVariableOptions, iterationItem } from './iteration';

describe('iteration variable contracts', () => {
  it('offers root and nested arrays, excluding fields inside array items', () => {
    const options = arrayVariableOptions([
      { id: 'a', data: { structOutputEnabled: true, structOutput: { data: [
        { name: 'struct', type: 'array', children: [{ name: 'tags', type: 'array' }] },
      ] } } },
      { id: 'b', data: { structOutputEnabled: true, structOutput: { data: [
        { name: 'struct', type: 'object', children: [{ name: 'records', type: 'array' }] },
      ] } } },
    ]);
    expect(options.map(option => option.selector)).toEqual([['a', 'struct'], ['b', 'struct', 'records']]);
  });

  it('defines current-item fields from the selected array schema', () => {
    expect(iterationItem({ itemsType: 'object', children: [{ name: 'score', type: 'number' }] }))
      .toMatchObject({ name: 'item', type: 'object', children: [{ name: 'score', type: 'number' }] });
  });
});
