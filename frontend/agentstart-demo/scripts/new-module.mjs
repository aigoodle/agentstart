import { existsSync, globSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

export function newModule(root, id, title = id) {
  if (!id || !/^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/.test(id) || !title.trim()) {
    throw Error('用法 pnpm module:new customers 客户档案，ID 用小写字母开头，可含数字和短横线')
  }
  const path = join(root, 'src/modules', id)
  if (existsSync(path)) throw Error('模块目录已存在，未覆盖 ' + path)
  if (['shell', 'workspace', 'login', 'api', 'chat', 'chatapi'].includes(id)) {
    throw Error('基座或开发代理已使用该名称 ' + id)
  }
  // Catch simple literal declarations even if the folder differs from the module ID.
  const conflict = new RegExp(`\\b(?:id\\s*:\\s*['"]${id}|path\\s*:\\s*['"]/${id})['"]`)
  for (const file of globSync(['src/modules/*/module.ts', 'src/builtin-modules/*.ts', 'src/builtin-modules/*/module.ts'], { cwd: root })) {
    if (conflict.test(readFileSync(join(root, file), 'utf8'))) throw Error('模块或路由冲突，请检查 ' + file)
  }
  mkdirSync(join(root, 'src/modules'), { recursive: true })
  mkdirSync(path)
  function write(file, text) {
    writeFileSync(join(path, file), text, { flag: 'wx' })
  }
  write('module.ts', `import { ProfileOutlined } from '@ant-design/icons-vue'
import { defineModule } from '@shell'

export default defineModule({
  id: '${id}',
  pages: [
    {
      name: '${id}.list', path: '/${id}', title: ${JSON.stringify(title.trim())},
      group: '业务管理', icon: ProfileOutlined, load: () => import('./List.vue'),
    },
    {
      name: '${id}.detail', path: '/${id}/:id', title: '详情',
      group: '业务管理', activeMenu: '${id}.list', load: () => import('./Detail.vue'),
    },
  ],
})
`)
  write('model.ts', `export const records = [
  { id: '1', name: '示例一' },
  { id: '2', name: '示例二' },
]
`)
  write('List.vue', `<script setup lang="ts">
import { ModulePage } from '@shell'
import { records } from './model'
</script>

<template>
  <ModulePage :title="String($route.meta.title)" demo>
    <div v-if="records.length" class="biz-panel biz-table-wrap">
      <table class="biz-table">
        <thead><tr><th scope="col">编号</th><th scope="col">名称</th></tr></thead>
        <tbody>
          <tr v-for="row in records" :key="row.id">
            <td>{{ row.id }}</td>
            <td><RouterLink :to="{ name: '${id}.detail', params: { id: row.id } }">{{ row.name }}</RouterLink></td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-else class="biz-empty">暂无记录</div>
  </ModulePage>
</template>
`)
  write('Detail.vue', `<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { ModulePage } from '@shell'
import { records } from './model'

const route = useRoute()
const record = computed(() => records.find(row => row.id === route.params.id))
</script>

<template>
  <ModulePage :title="record?.name ?? '未找到记录'" demo>
    <template #actions>
      <RouterLink class="biz-button" :to="{ name: '${id}.list' }">返回列表</RouterLink>
    </template>
    <p v-if="record">编号 {{ record.id }}</p>
  </ModulePage>
</template>
`)
  const name = id.replace(/-([a-z0-9])/g, (_, c) => c.toUpperCase()) + 'Module'
  return `已创建 src/modules/${id}。在 src/product/modules.ts 添加以下导入，并将 ${name} 加入 modules 数组。\nimport ${name} from '../modules/${id}/module'`
}

if (import.meta.main) {
  try {
    const [, , id, ...title] = process.argv
    console.log(newModule(join(import.meta.dirname, '..'), id, title.length ? title.join(' ') : id))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  }
}
