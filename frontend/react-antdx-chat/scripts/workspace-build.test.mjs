import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile, writeFile, mkdtemp, mkdir, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';

const root = fileURLToPath(new URL('../', import.meta.url));
const cache = path.join(root, 'node_modules/.tmp');
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'build-tests-'));
const source = await readFile(path.join(root, 'build/workspace-modules.ts'), 'utf8');
await writeFile(path.join(temp, 'plugin.mjs'), ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
}).outputText);
const { workspaceModules } = await import(pathToFileURL(path.join(temp, 'plugin.mjs')));
await rm(temp, { recursive: true, force: true });

function generated(env) {
  const plugin = workspaceModules(root, env);
  return plugin.load(plugin.resolveId('virtual:workspace-modules'));
}

test('slim releases generate imports only for selected modules and core', () => {
  const code = generated({ WORKSPACE_MODULES: 'erp' });
  assert.equal((code.match(/^import /gm) || []).length, 3);
  for (const id of ['home', 'chat', 'erp']) assert.ok(code.includes(`/modules/${id}/index.`));
  for (const id of ['skills', 'studio', 'engineering', 'assistant']) assert.ok(!code.includes(`/modules/${id}/`));
  assert.ok(!generated({ WORKSPACE_EXCLUDE_MODULES: 'studio,mes,aps,engineering' }).includes('/modules/studio/'));
});

test('invalid release selections fail before bundling', () => {
  assert.throws(() => generated({ WORKSPACE_MODULES: 'unknown' }), /Unknown/);
  assert.throws(() => generated({ WORKSPACE_EXCLUDE_MODULES: 'chat' }), /core/);
  assert.throws(() => generated({ WORKSPACE_MODULES: 'mes' }), /dependency: aps/);
  assert.throws(() => generated({ WORKSPACE_EXCLUDE_MODULES: 'tasks' }), /dependency: tasks/);
  assert.doesNotThrow(() => generated({ WORKSPACE_MODULES: 'mes,aps' }));
});

test('an accidental direct import of an excluded module fails the release', () => {
  const plugin = workspaceModules(root, { WORKSPACE_MODULES: 'erp' });
  assert.throws(() => plugin.generateBundle.call({ error: message => { throw new Error(message); } }, {}, {
    app: { type: 'chunk', modules: { [path.join(root, 'src/modules/skills/templates.tsx')]: {} } },
  }), /Excluded workspace module/);
});


test('digital human editor and studio can ship independently', () => {
  const human = generated({ WORKSPACE_MODULES: 'digital-human' });
  assert.ok(human.includes('/modules/digital-human/index.'));
  assert.ok(!human.includes('/modules/studio/'));
  const studio = generated({ WORKSPACE_MODULES: 'studio' });
  assert.ok(studio.includes('/modules/studio/index.'));
  assert.ok(!studio.includes('/modules/digital-human/'));
});

test('module entry additions and removals refresh discovery without restarting for ordinary assets', async () => {
  const { EventEmitter } = await import('node:events');
  const watcher = new EventEmitter();
  const httpServer = new EventEmitter();
  let restarts = 0;
  const plugin = workspaceModules(root, {});
  plugin.configureServer({ watcher, httpServer, restart: async () => { restarts++; }, config: { logger: { error: message => { throw new Error(message); } } } });
  watcher.emit('add', path.join(root, 'src/modules/new-app/Page.tsx'));
  watcher.emit('add', path.join(root, 'src/modules/new-app/assets/index.ts'));
  watcher.emit('add', path.join(root, 'src/platform/index.ts'));
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(restarts, 0);
  watcher.emit('add', path.join(root, 'src/modules/new-app/index.tsx'));
  watcher.emit('unlink', path.join(root, 'src/modules/old-app/index.ts'));
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(restarts, 1, 'batch entry changes into a single discovery pass');
  watcher.emit('add', path.join(root, 'src/modules/new-app/index.tsx'));
  httpServer.emit('close');
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(restarts, 1, 'closing the dev server cancels pending refreshes');
  assert.equal(watcher.listenerCount('add'), 0);
  assert.equal(watcher.listenerCount('unlink'), 0);
});
