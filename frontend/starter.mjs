// Run from a trusted release. Only paths declared here can be replaced.
import { createHash } from 'node:crypto'
import { cpSync, existsSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, readdirSync,
  realpathSync, renameSync, writeFileSync } from 'node:fs'
import { basename, dirname, join, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { parseArgs } from 'node:util'

const projects = {
  vue: {
    dir: 'agentstart-demo',
    owned: ['src/framework', 'src/builtin-modules', 'src/main.ts', 'vendor', 'mock'],
    manifests: ['package.json'],
  },
  react: {
    dir: 'react-antdx-chat',
    owned: ['packages', 'tooling/module-build', 'apps/workbench/src', 'apps/workbench/features.json'],
    manifests: ['package.json', 'apps/workbench/package.json'],
  },
}
const vueModules = { procurement: 'example', inventory: 'inventory', tickets: 'tickets' }
const { values, positionals: [kind, destination, ...extra] } = parseArgs({
  allowPositionals: true,
  options: {
    minimal: { type: 'boolean' }, apply: { type: 'boolean' },
    modules: { type: 'string', multiple: true }, record: { type: 'string' },
  },
})
const { minimal, apply, modules, record: version } = values
if (modules && (kind !== 'vue' || minimal || version !== undefined))
  throw new Error('--modules 仅用于创建 Vue 项目，不能与 --minimal 或 --record 同用')
const selected = modules ? modules[0].split(',') : []
if (modules && (modules.length !== 1 || new Set(selected).size !== selected.length
  || selected.some(id => !Object.hasOwn(vueModules, id))))
  throw new Error('--modules 请提供非空且不重复的模块名，可选 ' + Object.keys(vueModules).join(','))
if (!Object.hasOwn(projects, kind) || extra.length
  || (version !== undefined ? destination !== undefined || minimal || apply : !destination))
  throw new Error('node frontend/starter.mjs <vue|react> <项目目录> [--minimal | --modules 名单] [--apply] 或 <vue|react> --record <版本>')
const { dir, owned, manifests } = projects[kind]
const source = realpathSync(fileURLToPath(new URL(dir, import.meta.url)))
const record = 'starter.lock.json'
const json = file => JSON.parse(readFileSync(file, 'utf8'))
const ignore = name => ['node_modules', 'dist', '.git', '.idea', '.vscode', '.DS_Store'].includes(name)
  || name.endsWith('.tsbuildinfo') || name.endsWith('.local') || (name.startsWith('.env') && name !== '.env.example')

function digest(root, part) {
  const hash = createHash('sha256')
  function visit(rel) {
    const file = join(root, rel)
    const stat = lstatSync(file)
    if (stat.isSymbolicLink()) throw new Error('拒绝替换符号链接 ' + file)
    if (stat.isDirectory()) {
      for (const name of readdirSync(file).sort()) {
        if (!ignore(name)) visit(rel + '/' + name)
      }
    } else {
      if (!stat.isFile()) throw new Error('不支持的文件 ' + file)
      const data = readFileSync(file)
      hash.update(JSON.stringify([rel, data.length])).update(data)
    }
  }
  if (realpathSync(join(root, part)) !== join(root, part)) throw new Error('目录越界 ' + part)
  visit(part)
  return hash.digest('hex')
}
function validate(root) {
  if (!existsSync(join(root, record))) throw new Error('缺少版本基线，请先将业务定制迁入新模板 ' + root)
  const lock = json(join(root, record))
  if (lock.kind !== kind) throw new Error('项目类型不匹配')
  for (const path of owned) {
    if (digest(root, path) !== lock.files[path]) throw new Error('官方文件有本地改动，已停止升级 ' + join(root, path))
  }
  return lock
}
function copy(from, to, skip = () => false) {
  cpSync(from, to, { recursive: true, errorOnExist: true, force: false, filter(file) {
    if (ignore(basename(file)) || skip(file)) return false
    if (lstatSync(file).isSymbolicLink()) throw new Error('不复制符号链接 ' + file)
    return true
  } })
}

function createStarter(target) {
  if (!minimal && !selected.length) return copy(source, target)
  // Exclude optional business sources before copying. Never prune a customer project.
  const omit = kind === 'react'
    ? ['modules', 'docs/screenshots', 'scripts']
    : ['src/modules']
  copy(source, target, file => omit.some(name => file === join(source, name)))
  if (kind === 'vue') {
    mkdirSync(join(target, 'src/modules'))
    const imports = selected.map(id => {
      const dir = vueModules[id]
      copy(join(source, 'src/modules', dir), join(target, 'src/modules', dir))
      return `import ${id} from '../modules/${dir}/module'\n`
    })
    writeFileSync(join(target, 'src/product/modules.ts'),
      imports.join('') + `export const modules = [${selected.join(', ')}]\n`)
    return
  }
  mkdirSync(join(target, 'modules'))
  for (const script of ['workspace-modules.test.mjs', 'workspace-preview.test.mjs', 'workspace-boundaries.test.mjs',
    'check-module-boundaries.mjs', 'verify-packages.mjs']) {
    copy(join(source, 'scripts', script), join(target, 'scripts', script))
  }
  const list = join(target, 'apps/workbench/modules.json')
  writeFileSync(list, JSON.stringify(json(list).filter(item => item.id === 'chat'), null, 2) + '\n')
  for (const name of ['workbench', 'module-playground']) {
    const file = join(target, 'apps', name, 'package.json')
    const pkg = json(file)
    for (const dep of Object.keys(pkg.dependencies)) {
      if (dep.startsWith('@agentstart/module-')) delete pkg.dependencies[dep]
    }
    writeFileSync(file, JSON.stringify(pkg, null, 2) + '\n')
  }
  const file = join(target, 'package.json')
  const pkg = json(file)
  for (const key of Object.keys(pkg.scripts)) {
    if (key.startsWith('test:') && key !== 'test:packages' && key !== 'test:modules') delete pkg.scripts[key]
  }
  writeFileSync(file, JSON.stringify(pkg, null, 2) + '\n')
  console.log('首次安装执行 pnpm install --no-frozen-lockfile，提交裁剪后的锁文件')
}

function run() {
  if (version !== undefined) {
    if (!/^\d+\.\d+\.\d+$/.test(version)) throw new Error('需要版本号，例如 0.1.0')
    const files = Object.fromEntries(owned.map(path => [path, digest(source, path)]))
    writeFileSync(join(source, record), JSON.stringify({ kind, version, files }, null, 2) + '\n')
    return
  }
  const next = validate(source)
  const path = resolve(destination)
  const target = join(realpathSync(dirname(path)), basename(path))
  if (source === target || source.startsWith(target + sep) || target.startsWith(source + sep))
    throw new Error('源目录与目标目录必须相互独立')
  if (!existsSync(target)) {
    console.log('创建', kind, next.version, target)
    if (selected.length) console.log('启用业务模块', selected.join(', '))
    if (apply) createStarter(target)
    return
  }
  if (minimal) throw new Error('--minimal 仅用于创建新项目')
  if (selected.length) throw new Error('--modules 仅用于创建新项目')
  if (realpathSync(target) !== target) throw new Error('目标不能是符号链接')
  const old = validate(target)
  const changed = owned.filter(name => old.files[name] !== next.files[name])
  console.log(kind, old.version, '→', next.version, '替换范围', changed)
  for (const file of manifests) {
    const before = json(join(target, file))
    const after = json(join(source, file))
    for (const group of ['dependencies', 'devDependencies']) {
      for (const [name, version] of Object.entries(after[group] ?? {})) {
        if (kind === 'vue' && name === 'vue-agent-start') continue
        if (kind === 'react' && name.startsWith('@agentstart/module-')) continue
        if (before[group]?.[name] !== version) throw new Error('请先核对并合并 ' + file + ' 中的 ' + name + ' ' + version)
      }
    }
  }
  let manifest
  if (kind === 'vue') {
    const pkg = json(join(target, 'package.json'))
    const ui = json(join(source, 'package.json')).dependencies['vue-agent-start']
    if (pkg.dependencies['vue-agent-start'] !== ui) {
      if (!pkg.dependencies['vue-agent-start']?.startsWith('file:vendor/')) throw new Error('请先核对自定义组件库依赖')
      console.log('同步 vue-agent-start', ui)
      pkg.dependencies['vue-agent-start'] = ui
      manifest = JSON.stringify(pkg, null, 2) + '\n'
    }
  }
  if (!changed.length && !manifest && next.version === old.version) return
  if (!apply) return console.log('预览完成，使用 --apply 执行')
  const backup = mkdtempSync(join(dirname(target), basename(target) + '.backup-'))
  console.log('原文件备份', backup)
  const staged = join(backup, '.incoming')
  mkdirSync(staged)
  const paths = [...changed, record]
  for (const name of paths) copy(join(source, name), join(staged, name))
  if (manifest) {
    writeFileSync(join(staged, 'package.json'), manifest)
    paths.push('package.json')
  }
  const saved = []
  try {
    for (const name of paths) {
      mkdirSync(dirname(join(backup, name)), { recursive: true })
      renameSync(join(target, name), join(backup, name))
      saved.push(name)
      renameSync(join(staged, name), join(target, name))
    }
    validate(target)
  } catch (error) {
    for (const name of saved.reverse()) {
      if (existsSync(join(target, name))) renameSync(join(target, name), join(staged, name))
      renameSync(join(backup, name), join(target, name))
    }
    throw error
  }
  console.log('源码已更新，请在目标工程执行 pnpm install && pnpm build')
}
try { run() }
catch (error) {
  console.error(error.message)
  process.exitCode = 1
}
