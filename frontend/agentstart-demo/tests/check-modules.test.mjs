import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { test } from 'node:test'
import { checkModules } from '../scripts/check-modules.mjs'

function project(t) {
  const root = mkdtempSync(join(tmpdir(), 'agentstart-check-modules-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  function write(path, code) {
    const file = join(root, 'src/modules', path)
    mkdirSync(dirname(file), { recursive: true })
    writeFileSync(file, code)
  }
  return { root, write }
}

test('a minimal project works with an absent or empty modules directory', t => {
  const { root } = project(t)
  assert.deepEqual(checkModules(root), [])
  mkdirSync(join(root, 'src/modules'), { recursive: true })
  assert.deepEqual(checkModules(root), [])
})

test('a module can use its own files, @shell, and package subpaths', t => {
  const { root, write } = project(t)
  write('billing/module.ts', `
    import { defineModule } from '@shell'
    export * from './model'
    const load = () => import('./views/List.vue')
    // import '../fake'
  `)
  write('billing/views/List.vue', `<script setup lang="ts">
    import { ref } from 'vue'
    import { PlusOutlined } from '@ant-design/icons-vue'
    import type { Invoice } from '../model'
    const load = () => import(\`./tabs/\${name}.vue\`)
  </script>`)
  write('billing/model.test.mjs', "import { test } from 'node:test'")
  assert.deepEqual(checkModules(root), [])
})

test('cross-module and internal imports report the source location and path', t => {
  const { root, write } = project(t)
  write('billing/views/List.vue', `<script lang="ts">
    export { x } from '../../billing-extra/api'
  </script>
  <script setup lang="ts">
    import type { Page } from '@shell/registry'
    const load = () => import(\`../../../framework/\${name}\`)
  </script>`)
  write('billing/module.ts', "type User = import('src/framework/auth').User")
  write('billing/views/Other.vue', '<script src="../../../product/config.ts"></script>')
  write('billing/load.js', "import '@/product/config'\nconst load = () => import('/src/modules/other')")
  write('billing/load.cjs', "require('../other/model')\nconst load = name => import('../other/' + name)")
  const errors = checkModules(root).map(error => error.replaceAll('\\', '/').split('，')[0])
  assert.deepEqual(errors.sort(), [
    'src/modules/billing/views/List.vue:2 → ../../billing-extra/api',
    'src/modules/billing/views/List.vue:5 → @shell/registry',
    'src/modules/billing/views/List.vue:6 → ../../../framework/',
    'src/modules/billing/module.ts:1 → src/framework/auth',
    'src/modules/billing/views/Other.vue:1 → ../../../product/config.ts',
    'src/modules/billing/load.js:1 → @/product/config',
    'src/modules/billing/load.js:2 → /src/modules/other',
    'src/modules/billing/load.cjs:1 → ../other/model',
    'src/modules/billing/load.cjs:2 → ../other/',
  ].sort())
})
