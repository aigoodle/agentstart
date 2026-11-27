import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, readFile, rm, writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';

// Execute the actual TypeScript contracts using the compiler already used by the app.
const cache = fileURLToPath(new URL('../node_modules/.tmp/', import.meta.url));
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'workspace-tests-'));
let registry, navigation;
try {
  for (const name of ['modules', 'navigation']) {
    const source = await readFile(new URL(`../src/platform/${name}.ts`, import.meta.url), 'utf8');
    const result = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } });
    await writeFile(path.join(temp, `${name}.mjs`), result.outputText);
  }
  registry = await import(pathToFileURL(path.join(temp, 'modules.mjs')));
  navigation = await import(pathToFileURL(path.join(temp, 'navigation.mjs')));
} finally { await rm(temp, { recursive: true, force: true }); }

const page = (id, extra = {}) => ({ id, path: `/${id}`, label: id, description: '', icon: null,
  load: async () => ({ default: () => null }), ...extra });
const module = (id, extra = {}) => ({ id, pages: [page(id)], ...extra });

test('a new business module can contribute multiple pages without shell changes', () => {
  const result = registry.createModuleRegistry([
    module('home'), module('mes', { pages: [page('orders', { path: '/mes/orders' }), page('reporting', { path: '/mes/reporting' })] }),
    module('chat', { pages: [page('chat', { menu: false })] }),
  ]);
  assert.deepEqual(result.navigation.map(item => item.id), ['home', 'orders', 'reporting']);
  assert.equal(result.findPath('/mes/orders').moduleId, 'mes');
  assert.equal(result.findPage('reporting').path, '/mes/reporting');
  assert.equal(result.findPath('/unknown'), undefined);
});

test('conflicting module IDs, page IDs and paths fail during assembly', () => {
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('mes')]), /module/);
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('erp', { pages: [page('mes')] })]), /page/);
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('erp', { pages: [page('orders', { path: '/mes' })] })]), /path/);
  assert.throws(() => registry.createModuleRegistry([module('mes', { pages: [page('mes', { path: '/mes?tenant=1' })] })]), /path/);
});

test('missing and circular dependencies fail before loading any page', () => {
  assert.throws(() => registry.createModuleRegistry([module('mes', { dependsOn: ['missing'] })]), /Unknown/);
  assert.throws(() => registry.createModuleRegistry([
    module('mes', { dependsOn: ['erp'] }), module('erp', { dependsOn: ['mes'] }),
  ]), /Circular/);
  assert.doesNotThrow(() => registry.createModuleRegistry([
    module('mes', { dependsOn: ['erp'] }), module('erp'),
  ]));
});

test('navigation preserves encoded filter values and supports empty and unknown locations', () => {
  const hash = navigation.pageHash('/tasks', { project: '车间 A&/1', q: '排程? #+', empty: '' });
  const location = navigation.readWorkspaceLocation(hash);
  assert.equal(location.path, '/tasks');
  assert.equal(location.search.get('project'), '车间 A&/1');
  assert.equal(location.search.get('q'), '排程? #+');
  assert.equal(location.search.has('empty'), false);
  assert.equal(navigation.readWorkspaceLocation('').path, '/home');
  assert.equal(navigation.readWorkspaceLocation('#/unknown').path, '/unknown');
});
