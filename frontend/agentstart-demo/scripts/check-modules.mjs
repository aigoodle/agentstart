import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { dirname, join, relative, resolve, sep } from 'node:path'
import ts from 'typescript'
import { parse } from 'vue/compiler-sfc'

function allowed(specifier, file, moduleDir) {
  if (specifier === '@shell') return true
  const path = specifier.replaceAll('\\', '/').split(/[?#]/, 1)[0]
  if (path.startsWith('.')) {
    const target = resolve(dirname(file), path)
    return target === moduleDir || target.startsWith(moduleDir + sep)
  }
  // 保留第三方包及其子路径，拦截应用别名和绝对路径。
  return !/^(?:\/|[a-zA-Z]:\/|file:|(?:@shell|@|~|src)(?:\/|$))/.test(path)
}

function importPath(node) {
  if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) return node.moduleSpecifier
  if (ts.isImportTypeNode(node) && ts.isLiteralTypeNode(node.argument)) return node.argument.literal
  if (ts.isExternalModuleReference(node)) return node.expression
  if (ts.isCallExpression(node) && (node.expression.kind === ts.SyntaxKind.ImportKeyword
    || (ts.isIdentifier(node.expression) && node.expression.text === 'require'))) return node.arguments[0]
}

// 对 import(`../other/${name}`) 或字符串拼接，只检查能静态确定的开头。
function staticPrefix(path) {
  if (ts.isStringLiteralLike(path)) return path.text
  if (ts.isTemplateExpression(path)) return path.head.text
  if (ts.isBinaryExpression(path) && path.operatorToken.kind === ts.SyntaxKind.PlusToken) return staticPrefix(path.left)
}

export function checkModules(root) {
  const modules = resolve(root, 'src/modules')
  const violations = []
  if (!existsSync(modules)) return violations
  for (const entry of readdirSync(modules, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !/\.(vue|[cm]?[jt]sx?)$/.test(entry.name)) continue
    const file = join(entry.parentPath, entry.name)
    const parts = relative(modules, file).split(sep)
    if (parts.length < 2 || parts.includes('node_modules')) continue
    const moduleDir = join(modules, parts[0])
    function check(specifier, line) {
      if (!allowed(specifier, file, moduleDir)) {
        violations.push(`${relative(root, file)}:${line} → ${specifier}，业务模块只能引用本目录内的文件、@shell 或第三方包`)
      }
    }
    function inspect(filename, code, firstLine) {
      const source = ts.createSourceFile(filename, code, ts.ScriptTarget.Latest)
      function visit(node) {
        const path = importPath(node)
        const specifier = path && staticPrefix(path)
        if (specifier) check(specifier, firstLine + source.getLineAndCharacterOfPosition(path.getStart(source)).line)
        ts.forEachChild(node, visit)
      }
      visit(source)
    }

    const code = readFileSync(file, 'utf8')
    if (file.endsWith('.vue')) {
      const { descriptor } = parse(code, { filename: file })
      for (const block of [descriptor.script, descriptor.scriptSetup]) {
        if (!block) continue
        if (block.src) check(block.src, block.loc.start.line)
        else inspect(file + '.' + (block.lang || 'js'), block.content, block.loc.start.line)
      }
    } else inspect(file, code, 1)
  }
  return violations
}

if (import.meta.main) {
  const violations = checkModules(join(import.meta.dirname, '..'))
  if (violations.length) {
    console.error(violations.join('\n'))
    process.exitCode = 1
  } else console.log('业务模块依赖检查通过')
}
