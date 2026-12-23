// Maintainer-only task. Ship the library build without embedding the source maps.
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'

const library = resolve('../vue-agentstart')
const staging = mkdtempSync(join(tmpdir(), 'agentstart-ui-'))
const pkg = JSON.parse(readFileSync(join(library, 'package.json'), 'utf8'))
const pnpm = (cwd, ...args) => execFileSync('pnpm', args, { cwd, stdio: 'inherit' })
try {
  pnpm(library, 'build')
  for (const file of [...pkg.files, 'LICENSE']) {
    cpSync(join(library, file), join(staging, file), {
      recursive: true, filter: source => !source.endsWith('.map'),
    })
  }
  writeFileSync(join(staging, 'package.json'), JSON.stringify(pkg, null, 2))
  const output = join(staging, 'pack')
  pnpm(staging, 'pack', '--pack-destination', output)
  const base = pkg.name + '-' + pkg.version
  const archive = readFileSync(join(output, base + '.tgz'))
  const suffix = createHash('sha256').update(archive).digest('hex').slice(0, 10)
  const dest = 'vendor/' + base + '-' + suffix + '.tgz'
  mkdirSync('vendor', { recursive: true })
  writeFileSync(dest, archive)
  pnpm(process.cwd(), 'add', 'file:' + dest)
} finally {
  rmSync(staging, { recursive: true, force: true })
}
