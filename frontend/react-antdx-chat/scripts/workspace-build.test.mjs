import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFile, writeFile, mkdtemp, mkdir, rm, symlink } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
import { build } from 'vite';
const root = fileURLToPath(new URL('../', import.meta.url));
const cache = path.join(root, 'node_modules/.tmp');
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'build-tests-'));
const source = await readFile(path.join(root, 'tooling/module-build/workspace-modules.ts'), 'utf8');
await writeFile(path.join(temp, 'plugin.mjs'), ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
}).outputText);
const { workspaceModules } = await import(pathToFileURL(path.join(temp, 'plugin.mjs')));
await rm(temp, { recursive: true, force: true });
function generated(env) {
    const plugin = workspaceModules(root, env);
    return plugin.load(plugin.resolveId('virtual:workspace-modules'));
}
test('slim releases import only selected package manifests and core', () => {
    const code = generated({ WORKSPACE_MODULES: 'erp' });
    assert.equal((code.match(/^import /gm) || []).length, 9);
    for (const pkg of ['@agentstart/chat', '@agentstart/module-erp']) assert.ok(code.includes(`"${pkg}"`));
    for (const id of ['home', 'applications', 'skills', 'tasks', 'organization', 'projects', 'artifacts']) assert.ok(code.includes(`/apps/workbench/src/features/${id}/index.`));
    assert.ok(!code.includes('/features/assistant/'));
    assert.ok(!code.includes('@agentstart/module-home'));
    assert.ok(!code.includes('@agentstart/module-studio'));
});
test('invalid releases fail before bundling and required navigation dependencies remain explicit', () => {
    assert.throws(() => generated({ WORKSPACE_MODULES: 'unknown' }), /Unknown/);
    assert.throws(() => generated({ WORKSPACE_EXCLUDE_MODULES: 'chat' }), /core/);
    assert.throws(() => generated({ WORKSPACE_MODULES: 'mes' }), /dependency: aps/);
    assert.throws(() => generated({ WORKSPACE_EXCLUDE_MODULES: 'tasks' }), /core/);
    assert.throws(() => generated({ WORKSPACE_MODULES: 'oa', WORKSPACE_EXCLUDE_MODULES: 'oa' }), /selected and excluded: oa/);
    assert.doesNotThrow(() => generated({ WORKSPACE_MODULES: 'mes,aps' }));
});
test('Tailwind skips the omitted module directories but keeps selected modules and the shell', () => {
    const plugin = workspaceModules(root, { WORKSPACE_MODULES: 'mes,aps' });
    const style = path.join(root, 'packages/ui/src/style.css').replaceAll(path.sep, '/');
    const { code } = plugin.transform('/* shared styles */', style);
    assert.match(code, /@source not ".*\/modules\/studio";/);
    assert.doesNotMatch(code, /modules\/(mes|aps)|packages\/chat/);
    assert.equal(plugin.transform('', path.join(root, 'modules/mes/src/style.css')), undefined);
    assert.equal(workspaceModules(root, {}).transform('', style), undefined);
});
test('accidental source or built imports of excluded packages fail the release', () => {
    const plugin = workspaceModules(root, { WORKSPACE_MODULES: 'erp' });
    for (const file of ['modules/studio/src/Page.tsx', 'modules/studio/dist/components.js']) {
        assert.throws(() => plugin.generateBundle.call({ error: message => { throw new Error(message); } }, {}, {
            app: { type: 'chunk', modules: { [path.join(root, file)]: {} } },
        }), /Excluded workspace module/);
    }
});
test('digital human and studio remain independent installation choices', () => {
    const human = generated({ WORKSPACE_MODULES: 'digital-human' });
    assert.ok(human.includes('@agentstart/module-digital-human'));
    assert.ok(!human.includes('@agentstart/module-studio'));
    assert.ok(!generated({ WORKSPACE_MODULES: 'studio' }).includes('@agentstart/module-digital-human'));
});
async function buildChunks(app, selection) {
    const result = await build({
        root: path.join(root, 'apps', app), configFile: false, envFile: false, logLevel: 'silent',
        resolve: { conditions: ['source', 'module', 'browser'] },
        plugins: [workspaceModules(root, { WORKSPACE_MODULES: selection })],
        build: { write: false, minify: false, reportCompressedSize: false },
    });
    return [result].flat().flatMap(({ output }) => output.filter(item => item.type === 'chunk'));
}
test('Copilot loads without the workbench registration or its business packages', async () => {
    const chunks = await buildChunks('workbench', 'erp');
    const byFile = new Map(chunks.map(chunk => [chunk.fileName, chunk]));
    function staticModules(entry) {
        const reachable = new Set([entry]);
        for (const chunk of reachable) for (const name of chunk.imports) reachable.add(byFile.get(name));
        return [...reachable].flatMap(chunk => Object.keys(chunk.modules));
    }
    const entry = chunks.find(chunk => chunk.isEntry);
    const layouts = entry.dynamicImports.map(name => byFile.get(name));
    const copilot = staticModules(layouts.find(chunk => chunk.name === 'CopilotApp'));
    const workbench = staticModules(layouts.find(chunk => chunk.name === 'WorkspaceApp'));
    const assistant = path.join(root, 'packages/chat/src/Copilot.tsx');
    const business = path.join(root, 'modules/erp/src/index.tsx');
    assert.ok(copilot.includes(assistant) && !copilot.includes(business));
    assert.ok(workbench.includes(business) && !workbench.includes(assistant));
});
test('the playground resolves only selected business packages from the workbench installation', async () => {
    const playground = path.join(root, 'apps/module-playground');
    const { dependencies } = JSON.parse(await readFile(path.join(playground, 'package.json'), 'utf8'));
    assert.ok(!Object.keys(dependencies).some(name => name.startsWith('@agentstart/module-')));
    const chunks = await buildChunks('module-playground', 'office,oa');
    const files = chunks.flatMap(chunk => Object.keys(chunk.modules));
    const business = files.filter(file => file.startsWith(path.join(root, 'modules') + path.sep));
    const names = new Set(business.map(file => path.relative(path.join(root, 'modules'), file).split(path.sep)[0]));
    assert.deepEqual(names, new Set(['oa', 'office']));
    for (const id of names) assert.ok(files.includes(path.join(root, 'modules', id, 'src/index.tsx')));
});
test('new source files are watched in active workspace packages outside the Vite root', async () => {
    const { EventEmitter } = await import('node:events');
    const watcher = new EventEmitter();
    const watched = new Set();
    watcher.add = paths => paths.forEach(file => watched.add(file));
    workspaceModules(root, { WORKSPACE_MODULES: 'digital-human' }).configureServer({ watcher });
    assert.ok(watched.has(path.join(root, 'modules/digital-human/src')));
    assert.ok(watched.has(path.join(root, 'packages/chat/src')));
    assert.ok(!watched.has(path.join(root, 'modules/studio/src')));
});
test('editing the product installation list restarts discovery; ordinary source edits use HMR', async () => {
    const { EventEmitter } = await import('node:events');
    const watcher = new EventEmitter(); watcher.add = () => {};
    const httpServer = new EventEmitter(); let restarts = 0;
    workspaceModules(root, {}).configureServer({ watcher, httpServer, restart: async () => { restarts++; }, config: { logger: { error: message => { throw new Error(message); } } } });
    watcher.emit('change', path.join(root, 'modules/erp/src/Page.tsx'));
    await new Promise(resolve => setTimeout(resolve, 150)); assert.equal(restarts, 0);
    watcher.emit('change', path.join(root, 'apps/workbench/features.json'));
    watcher.emit('change', path.join(root, 'modules/erp/package.json'));
    await new Promise(resolve => setTimeout(resolve, 150)); assert.equal(restarts, 1);
    watcher.emit('change', path.join(root, 'apps/workbench/modules.json')); httpServer.emit('close');
    await new Promise(resolve => setTimeout(resolve, 150)); assert.equal(restarts, 1);
    assert.equal(watcher.listenerCount('change'), 0);
});
test('business packages expose registration and component entries without deep exports', async () => {
    const installations = JSON.parse(await readFile(path.join(root, 'apps/workbench/modules.json'), 'utf8'));
    for (const module of installations.filter(item => item.package)) {
        const folder = module.id === 'chat' ? 'packages/chat' : `modules/${module.id}`;
        const pkg = JSON.parse(await readFile(path.join(root, folder, 'package.json'), 'utf8'));
        assert.ok(pkg.exports['.']); assert.ok(pkg.exports['./components']);
        assert.ok(!Object.keys(pkg.exports).some(key => key.includes('*') || key.includes('model')));
        assert.deepEqual(pkg.agentstart.dependsOn, module.dependsOn ?? []);
    }
});

test('workbench features are owned by the host and never installed by business packages', async () => {
    const features = JSON.parse(await readFile(path.join(root, 'apps/workbench/features.json'), 'utf8'));
    assert.deepEqual(features.map(item => item.id).sort(), ['applications', 'artifacts', 'home', 'organization', 'projects', 'skills', 'tasks']);
    const app = JSON.parse(await readFile(path.join(root, 'apps/workbench/package.json'), 'utf8'));
    const installations = JSON.parse(await readFile(path.join(root, 'apps/workbench/modules.json'), 'utf8'));
    for (const feature of features) {
        assert.ok(!installations.some(item => item.id === feature.id));
        assert.ok(!app.dependencies[`@agentstart/module-${feature.id}`]);
        assert.throws(() => generated({ WORKSPACE_EXCLUDE_MODULES: feature.id }), /core/);
    }
    for (const item of installations.filter(item => item.package)) {
        const folder = item.id === 'chat' ? 'packages/chat' : `modules/${item.id}`;
        const pkg = JSON.parse(await readFile(path.join(root, folder, 'package.json'), 'utf8'));
        for (const feature of features) assert.ok(!pkg.peerDependencies?.[`@agentstart/module-${feature.id}`]);
    }
});

test('local product modules can be installed without a package or framework edits', async () => {
    const dir = await mkdtemp(path.join(cache, 'customer-'));
    const app = path.join(dir, 'apps/workbench');
    try {
        await mkdir(path.join(app, 'product/modules/orders'), { recursive: true });
        await writeFile(path.join(app, 'features.json'), '[]');
        await writeFile(path.join(app, 'product/modules/orders/index.tsx'), 'export default {}');
        const chat = { id: 'chat', package: '@agentstart/chat' };
        const setEntries = entry => writeFile(path.join(app, 'modules.json'),
            JSON.stringify([chat, { id: 'orders', entry, dependsOn: ['chat'] }]));
        await mkdir(path.join(app, 'node_modules/@agentstart/chat'), { recursive: true });
        await writeFile(path.join(app, 'node_modules/@agentstart/chat/package.json'),
            JSON.stringify({ name: chat.package, agentstart: { id: 'chat' } }));
        await setEntries('./product/modules/orders/index.tsx');
        const plugin = workspaceModules(dir, {});
        assert.match(plugin.load(plugin.resolveId('virtual:workspace-modules')), /product\/modules\/orders/);
        const watched = new Set();
        plugin.configureServer({ watcher: { add: paths => paths.forEach(file => watched.add(file)), on() {} } });
        assert.ok(watched.has(path.join(app, 'product/modules/orders')));
        const slim = workspaceModules(dir, { WORKSPACE_EXCLUDE_MODULES: 'orders' });
        assert.doesNotMatch(slim.load(slim.resolveId('virtual:workspace-modules')), /orders/);
        assert.match(slim.transform('', path.join(dir, 'packages/ui/src/style.css').replaceAll(path.sep, '/')).code,
            /@source not ".*\/product\/modules\/orders";/);
        await setEntries('./product/modules/orders/../../../features.json');
        assert.throws(() => workspaceModules(dir, {}), /Invalid workspace entry/);
        await setEntries('./product/modules/orders/');
        assert.throws(() => workspaceModules(dir, {}), /Invalid workspace entry/);
        await symlink(path.join(app, 'features.json'), path.join(app, 'product/modules/orders/escape.tsx'));
        await setEntries('./product/modules/orders/escape.tsx');
        assert.throws(() => workspaceModules(dir, {}), /Invalid workspace entry/);
        await writeFile(path.join(app, 'modules.json'), JSON.stringify([{ ...chat, dependsOn: 'tasks' }]));
        assert.throws(() => workspaceModules(dir, {}), /Invalid module installation.*modules.json/);
    } finally {
        await rm(dir, { recursive: true, force: true });
    }
});
