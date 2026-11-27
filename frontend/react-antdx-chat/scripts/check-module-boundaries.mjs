import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';

const root = fileURLToPath(new URL('../src/', import.meta.url));
async function files(dir) {
  const entries = await readdir(dir, { withFileTypes: true });
  return (await Promise.all(entries.map(entry => entry.isDirectory()
    ? files(path.join(dir, entry.name)) : path.join(dir, entry.name)))).flat();
}

// Existing chat transport and shared presentation adapters remain compatible with Copilot.
const adapters = {
  chat: new Set(['lib/useChat', 'lib/useHostBridge', 'lib/provider', '_utils/locale',
    'components/AiBotIcon', 'components/AgentApprovalCard']),
  skills: new Set(['_utils/locale']),
};
const violations = [];
for (const file of await files(root)) {
  if (!/\.tsx?$/.test(file)) continue;
  const owner = path.relative(root, file).split(path.sep);
  if (!['modules', 'platform', 'shell'].includes(owner[0])) continue;
  const source = ts.createSourceFile(file, await readFile(file, 'utf8'), ts.ScriptTarget.Latest, true);
  const check = node => {
    let specifier;
    if ((ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) && node.moduleSpecifier
      && ts.isStringLiteral(node.moduleSpecifier)) specifier = node.moduleSpecifier.text;
    if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword
      && node.arguments[0] && ts.isStringLiteral(node.arguments[0])) specifier = node.arguments[0].text;
    if (specifier?.startsWith('.')) {
      const target = path.relative(root, path.resolve(path.dirname(file), specifier))
        .replaceAll(path.sep, '/').replace(/\.(tsx?|jsx?)$/, '');
      const parts = target.split('/');
      let reason;
      if (owner[0] === 'platform' && ['modules', 'shell', 'lib', 'components', '_utils'].includes(parts[0])) {
        reason = 'platform must not depend on application implementations';
      }
      if (owner[0] === 'modules') {
        if (parts[0] === 'shell') reason = 'business modules must not import the shell';
        if (['lib', 'components', '_utils'].includes(parts[0]) && !adapters[owner[1]]?.has(target)) {
          reason = 'use a platform contract, not legacy application internals';
        }
      }
      if (parts[0] === 'modules' && (owner[0] !== 'modules' || owner[1] !== parts[1])
        && parts.length > 2 && !(parts.length === 3 && parts[2] === 'index')) {
        reason = 'consume another module through its public index';
      }
      if (reason) violations.push(`${path.relative(root, file)} → ${specifier}: ${reason}`);
    }
    ts.forEachChild(node, check);
  };
  check(source);
}
if (violations.length) {
  console.error(violations.join('\n'));
  process.exitCode = 1;
} else console.log('Module boundaries passed.');
