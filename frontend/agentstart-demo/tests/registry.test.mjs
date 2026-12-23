import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createRegistry } from '../src/framework/registry.ts'

const list = { name: 'Orders', path: '/orders', group: '采购', permission: 'read' }
const detail = { name: 'Order', path: '/orders/:id', group: '采购', activeMenu: 'Orders', permission: 'detail' }
const catalog = { id: 'purchase', pages: [list, detail] }

test('static menu, search and detail guards use one permission model', () => {
  const registry = createRegistry([catalog])
  assert.deepEqual(registry.menus([]), [])
  assert.deepEqual(registry.menus(['read']), [{ group: '采购', items: [list] }])
  assert.equal(registry.allowed(detail, ['detail']), false)
  assert.equal(registry.allowed(detail, ['read']), false)
  assert.equal(registry.allowed(detail, ['read', 'detail']), true)
  assert.deepEqual(createRegistry([]).menus([]), [])
})

test('reject duplicate, reserved and ambiguous routes before mounting', () => {
  assert.throws(() => createRegistry([catalog, catalog]), /module/)
  for (const page of [
    { ...list, name: 'X', path: '/LOGIN' }, { ...list, path: '/other' },
    { ...detail, name: 'X', path: '/orders/:number' },
    { ...detail, name: 'X', path: '/other/:id', activeMenu: 'missing' },
  ]) assert.throws(() => createRegistry([{ ...catalog, pages: [...catalog.pages, page] }]))
})

test('providers follow dependency order and missing/circular dependencies fail', () => {
  const a = { id: 'a', provider: {}, pages: [], dependsOn: ['b'] }
  const b = { id: 'b', provider: {}, pages: [] }
  assert.deepEqual(createRegistry([a, b]).providers, [b.provider, a.provider])
  assert.throws(() => createRegistry([a]), /Missing/)
  assert.throws(() => createRegistry([a, { ...b, dependsOn: ['a'] }]), /Circular/)
})
