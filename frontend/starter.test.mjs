import assert from 'node:assert/strict'
import { test } from 'node:test'
import { spawnSync } from 'node:child_process'
import { cpSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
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
    writeFileSync(official, 'customer patch')
    const conflict = spawnSync(process.execPath, [release, kind, target, '--apply'], { encoding: 'utf8' })
    assert.equal(conflict.status, 1)
    assert.match(conflict.stderr, /本地改动/)
    assert.equal(readFileSync(official, 'utf8'), 'customer patch')
  })
}
