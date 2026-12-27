import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { newModule } from '../scripts/new-module.mjs'

test('generate isolated list and detail, keep user files and reject conflicting IDs', t => {
  const root = mkdtempSync(join(tmpdir(), 'vue-new-module-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  for (const id of [undefined, '../bad', 'a/b', 'workspace', 'shell', 'two words', 'my--page']) {
    assert.throws(() => newModule(root, id))
  }
  assert.deepEqual(readdirSync(root), [])
  const title = '客户 "ABC" 档案'
  const message = newModule(root, 'my-customers', title)
  assert.match(message, /import myCustomersModule from '..\/modules\/my-customers\/module'/)
  const dir = join(root, 'src/modules/my-customers')
  assert.deepEqual(readdirSync(dir).sort(), ['Detail.vue', 'List.vue', 'model.ts', 'module.ts'])
  const manifest = readFileSync(join(dir, 'module.ts'), 'utf8')
  assert.ok(manifest.includes(JSON.stringify(title)))
  assert.match(manifest, /activeMenu: 'my-customers.list'/)
  writeFileSync(join(dir, 'module.ts'), "export default { id: 'customers' }")
  assert.throws(() => newModule(root, 'my-customers'), /已存在/)
  assert.throws(() => newModule(root, 'customers'), /冲突/)
})
