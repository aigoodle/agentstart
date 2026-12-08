import { readdirSync, readFileSync, existsSync } from 'node:fs';
import path from 'node:path';
import ts from 'typescript';
import type { Plugin } from 'vite';

const virtualId = 'virtual:workspace-modules';
const resolvedId = '\0' + virtualId;
const core = ['home', 'chat'];

/** Generate imports only for shipped modules; excluded modules never enter Rollup's graph. */
export function workspaceModules(root: string, env: Record<string, string>): Plugin {
  const dir = path.join(root, 'src/modules');
  const manifests = readdirSync(dir).sort().flatMap(name => {
    const entry = ['index.tsx', 'index.ts'].map(file => path.join(dir, name, file)).find(existsSync);
    if (!entry) return [];
    const source = ts.createSourceFile(entry, readFileSync(entry, 'utf8'), ts.ScriptTarget.Latest, true);
    const exported = source.statements.find(ts.isExportAssignment);
    if (!exported) return [];
    let expression = exported.expression;
    while (ts.isSatisfiesExpression(expression) || ts.isAsExpression(expression) || ts.isParenthesizedExpression(expression)) expression = expression.expression;
    if (!ts.isObjectLiteralExpression(expression)) throw new Error(`${entry}: default export must be a module manifest object`);
    const properties = expression.properties;
    const property = (key: string) => properties.find(item => ts.isPropertyAssignment(item) && item.name.getText(source).replace(/["']/g, '') === key) as ts.PropertyAssignment | undefined;
    const id = property('id')?.initializer;
    if (!id || !ts.isStringLiteral(id) || id.text !== name) throw new Error(`${entry}: module id must match directory name ${name}`);
    const deps = property('dependsOn')?.initializer;
    if (deps && (!ts.isArrayLiteralExpression(deps) || deps.elements.some(item => !ts.isStringLiteral(item)))) throw new Error(`${entry}: dependsOn must be a literal string array`);
    return [{ id: name, entry, dependencies: deps && ts.isArrayLiteralExpression(deps) ? deps.elements.map(item => (item as ts.StringLiteral).text) : [] }];
  });
  const parse = (value?: string) => value?.split(',').map(id => id.trim()).filter(Boolean) ?? [];
  const included = parse(env.WORKSPACE_MODULES);
  const excluded = parse(env.WORKSPACE_EXCLUDE_MODULES);
  for (const id of [...included, ...excluded]) {
    if (!manifests.some(item => item.id === id)) throw new Error(`Unknown workspace module: ${id}`);
  }
  for (const id of core) if (excluded.includes(id)) throw new Error(`Cannot exclude core workspace module: ${id}`);
  const selected = manifests.filter(item => (included.length === 0 || [...core, ...included].includes(item.id)) && !excluded.includes(item.id));
  const visited = new Set<string>();
  const visiting = new Set<string>();
  function visit(id: string) {
    if (visiting.has(id)) throw new Error(`Circular workspace module dependency: ${id}`);
    if (visited.has(id)) return;
    const item = selected.find(item => item.id === id);
    if (!item) throw new Error(`Missing workspace module dependency: ${id}`);
    visiting.add(id);
    item.dependencies.forEach(visit);
    visiting.delete(id);
    visited.add(id);
  }
  [...core, ...selected.map(item => item.id)].forEach(visit);
  return {
    name: 'workspace-modules',
    configureServer(server) {
      // Entry discovery runs when the config is loaded. New/removed modules need a
      // fresh discovery pass, otherwise their pages never reach home or applications.
      let timer: ReturnType<typeof setTimeout> | undefined;
      const refresh = (file: string) => {
        const relative = path.relative(dir, file).replaceAll(path.sep, '/');
        if (!/^[^/]+\/index\.tsx?$/.test(relative)) return;
        clearTimeout(timer);
        timer = setTimeout(() => {
          void server.restart().catch(error => server.config.logger.error(`Workspace module reload failed: ${error}`));
        }, 100);
      };
      server.watcher.on('add', refresh).on('unlink', refresh);
      server.httpServer?.once('close', () => {
        clearTimeout(timer);
        server.watcher.off('add', refresh).off('unlink', refresh);
      });
    },
    generateBundle(_options, bundle) {
      const omitted = manifests.filter(item => !selected.includes(item)).map(item => path.dirname(item.entry).replaceAll(path.sep, '/') + '/');
      for (const output of Object.values(bundle)) {
        if (output.type !== 'chunk') continue;
        for (const id of Object.keys(output.modules)) {
          if (omitted.some(dir => id.replaceAll(path.sep, '/').startsWith(dir))) {
            this.error(`Excluded workspace module imported by shipped code: ${id}`);
          }
        }
      }
    },
    resolveId: id => id === virtualId ? resolvedId : undefined,
    load(id) {
      if (id !== resolvedId) return;
      return selected.map((item, i) => `import m${i} from ${JSON.stringify(item.entry.replaceAll(path.sep, '/'))};`).join('\n')
        + `\nexport default [${selected.map((_, i) => `m${i}`).join(',')}];`;
    },
  };
}
