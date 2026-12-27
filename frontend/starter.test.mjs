import assert from 'node:assert/strict'
import { test } from 'node:test'
import { spawnSync } from 'node:child_process'
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const tool = fileURLToPath(new URL('starter.mjs', import.meta.url))
for (const [kind, project, shared, user] of [
  ['vue', 'agentstart-demo', 'src/framework/Layout.vue', 'src/product/config.ts'],
  ['react', 'react-antdx-chat', 'packages/runtime/src/Workbench.tsx', 'apps/workbench/product/config.tsx'],
]) {
  test(kind + ' clean export, dry run, replace, preserve and detect conflicts', t => {
    const root = mkdtempSync(join(tmpdir(), 'starter-test-'))
    t.after(() => rmSync(root, { recursive: true, force: true }))
    const release = join(root, 'starter.mjs')
    const target = join(root, 'customer')
    const run = (script, ...args) => {
      const result = spawnSync(process.execPath, [script, kind, ...args], { encoding: 'utf8' })
      assert.equal(result.status, 0, result.stderr)
    }
    cpSync(tool, release)
    run(tool, join(root, project), '--apply')
    run(tool, target, '--minimal', '--apply')
    assert.ok(!existsSync(join(target, 'node_modules')))
    const list = join(target, 'apps/workbench/modules.json')
    const entry = join(target, 'apps/workbench/product/modules/orders/index.tsx')
    if (kind === 'vue') {
      assert.deepEqual(readdirSync(join(target, 'src/modules')), [])
      assert.equal(readFileSync(join(target, 'src/product/modules.ts'), 'utf8'), 'export const modules = []\n')
    }
    if (kind === 'react') {
      const installed = JSON.parse(readFileSync(list, 'utf8'))
      assert.deepEqual(installed.map(item => item.id), ['chat'])
      for (const script of ['workspace-modules', 'workspace-preview', 'workspace-boundaries']) {
        assert.ok(existsSync(join(target, 'scripts', script + '.test.mjs')))
      }
      assert.ok(!existsSync(join(target, 'modules/studio')))
      assert.ok(!existsSync(join(target, 'apps/workbench/public/demo/citrus-campaign.png')))
      mkdirSync(join(target, 'apps/workbench/product/modules/orders'), { recursive: true })
      writeFileSync(entry, "export default { id: 'orders', pages: [] }")
      installed.push({ id: 'orders', entry: './product/modules/orders/index.tsx' })
      writeFileSync(list, JSON.stringify(installed))
    }
    const local = join(target, user)
    const official = join(target, shared)
    const original = readFileSync(official, 'utf8')
    writeFileSync(local, 'customer customization')
    writeFileSync(join(root, project, shared), 'v2')
    run(release, '--record', '0.2.0')
    run(release, target)
    assert.equal(readFileSync(official, 'utf8'), original)
    run(release, target, '--apply')
    assert.equal(readFileSync(official, 'utf8'), 'v2')
    assert.equal(readFileSync(local, 'utf8'), 'customer customization')
    if (kind === 'react') {
      assert.equal(JSON.parse(readFileSync(list, 'utf8')).at(-1).id, 'orders')
      assert.equal(readFileSync(entry, 'utf8'), "export default { id: 'orders', pages: [] }")
    }
    writeFileSync(official, 'customer patch')
    const conflict = spawnSync(process.execPath, [release, kind, target, '--apply'], { encoding: 'utf8' })
    assert.equal(conflict.status, 1)
    assert.match(conflict.stderr, /本地改动/)
    assert.equal(readFileSync(official, 'utf8'), 'customer patch')
  })
}

test('vue --modules previews and exports only selected demos, preserving their order', t => {
  const root = mkdtempSync(join(tmpdir(), 'starter-vue-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const target = join(root, 'customer')
  const selected = ['vue', target, '--modules', 'tickets,procurement']
  const run = (...args) => {
    const result = spawnSync(process.execPath, [tool, ...args], { encoding: 'utf8' })
    assert.equal(result.status, 0, result.stderr)
    return result.stdout
  }
  assert.match(run(...selected), /tickets, procurement/)
  assert.ok(!existsSync(target))
  run(...selected, '--apply')
  assert.deepEqual(readdirSync(join(target, 'src/modules')).sort(), ['example', 'tickets'])
  for (const dir of ['example', 'tickets']) {
    assert.ok(existsSync(join(target, 'src/modules', dir, 'module.ts')))
  }
  const registry = join(target, 'src/product/modules.ts')
  assert.equal(readFileSync(registry, 'utf8'), [
    "import tickets from '../modules/tickets/module'",
    "import procurement from '../modules/example/module'",
    'export const modules = [tickets, procurement]', '',
  ].join('\n'))
  const single = join(root, 'single')
  run('vue', single, '--apply', '--modules', 'inventory')
  assert.deepEqual(readdirSync(join(single, 'src/modules')), ['inventory'])
  assert.match(readFileSync(join(single, 'src/product/modules.ts'), 'utf8'), /export const modules = \[inventory\]/)
})

test('reject unsafe or conflicting --modules options without writing a project or baseline', t => {
  const root = mkdtempSync(join(tmpdir(), 'starter-options-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const release = join(root, 'starter.mjs')
  const source = join(root, 'agentstart-demo')
  const target = join(root, 'customer')
  cpSync(tool, release)
  const full = spawnSync(process.execPath, [tool, 'vue', source, '--apply'], { encoding: 'utf8' })
  assert.equal(full.status, 0, full.stderr)
  assert.match(readFileSync(join(source, 'src/product/modules.ts'), 'utf8'), /procurement, inventory, tickets, agentstart, ui/)
  const baseline = readFileSync(join(source, 'starter.lock.json'), 'utf8')
  const reject = (...args) => {
    const result = spawnSync(process.execPath, [release, ...args], { encoding: 'utf8' })
    assert.equal(result.status, 1, args.join(' '))
    assert.match(result.stderr, /--modules/)
  }
  for (const value of ['', 'tickets,', 'constructor', '../framework', 'inventory,inventory', 'ui']) {
    reject('vue', target, '--modules', value, '--apply')
  }
  reject('vue', target, '--modules')
  reject('vue', target, '--modules', 'inventory', '--modules', 'tickets', '--apply')
  reject('vue', target, '--minimal', '--modules', 'inventory', '--apply')
  reject('react', target, '--modules', 'inventory', '--apply')
  reject('vue', '--record', '9.9.9', '--modules', 'inventory')
  assert.equal(readFileSync(join(source, 'starter.lock.json'), 'utf8'), baseline)
  assert.ok(!existsSync(target))
  mkdirSync(target)
  reject('vue', target, '--modules', 'tickets', '--apply')
  assert.deepEqual(readdirSync(target), [])
})
