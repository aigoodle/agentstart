import assert from 'node:assert/strict';
import { access, cp, mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import { build } from 'vite';
import ts from 'typescript';
const root = fileURLToPath(new URL('../', import.meta.url));
const installations = JSON.parse(await readFile(path.join(root, 'apps/workbench/modules.json'), 'utf8'));
const hasDrama = installations.some(item => item.package === '@agentstart/module-short-drama');
const folders = ['packages/sdk', 'packages/client', 'packages/ui', 'packages/runtime', ...installations.filter(item => item.package).map(item => item.id === 'chat' ? 'packages/chat' : `modules/${item.id}`)];
for (const folder of folders) {
    const pkg = JSON.parse(await readFile(path.join(root, folder, 'package.json'), 'utf8'));
    for (const value of Object.values(pkg.exports)) {
        for (const target of typeof value === 'string' ? [value] : [value.types, value.import, value.default].filter(Boolean)) await access(path.join(root, folder, target));
    }
}
const sdk = await import(pathToFileURL(path.join(root, 'packages/sdk/dist/index.js')));
const navigation = await import(pathToFileURL(path.join(root, 'packages/sdk/dist/navigation.js')));
assert.equal(sdk.WorkspaceNavigationContext, navigation.WorkspaceNavigationContext, 'root and subpath must share the same Context instance');
const cache = path.join(root, 'apps/workbench/node_modules/.tmp'); await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'package-consumer-'));
try {
    // Simulate installation of the packed files, with no source tree available.
    for (const folder of folders) {
        const pkg = JSON.parse(await readFile(path.join(root, folder, 'package.json'), 'utf8'));
        const target = path.join(temp, 'node_modules', pkg.name);
        await mkdir(target, { recursive: true });
        assert.ok(pkg.publishConfig?.exports);
        assert.ok(!JSON.stringify(pkg.publishConfig.exports).includes('"source"'));
        await cp(path.join(root, folder, 'dist'), path.join(target, 'dist'), { recursive: true });
        await writeFile(path.join(target, 'package.json'), JSON.stringify({ ...pkg, exports: pkg.publishConfig.exports, devDependencies: undefined, publishConfig: undefined }));
    }
    await writeFile(path.join(temp, 'index.html'), '<div id="root"></div><script type="module" src="./main.tsx"></script>');
    await writeFile(path.join(temp, 'main.tsx'), `
import { createRoot } from 'react-dom/client';
import { WorkspaceProvider } from '@agentstart/runtime';
import { ChatWindow } from '@agentstart/chat/components';
import chat from '@agentstart/chat';
${hasDrama ? `import { Page } from '@agentstart/module-short-drama/components';
import shortDrama from '@agentstart/module-short-drama';
import '@agentstart/module-short-drama/style.css';` : ''}
import '@agentstart/ui/style.css';
import '@agentstart/chat/style.css';
createRoot(document.getElementById('root')!).render(<WorkspaceProvider modules={[chat${hasDrama ? ', shortDrama' : ''}]}>
    ${hasDrama ? '<Page />' : ''}<ChatWindow messages={[]} onSend={text => console.log(text)} />
</WorkspaceProvider>);
`);
    const program = ts.createProgram([path.join(temp, 'main.tsx')], {
        target: ts.ScriptTarget.ES2023, module: ts.ModuleKind.ESNext, moduleResolution: ts.ModuleResolutionKind.Bundler,
        jsx: ts.JsxEmit.ReactJSX, noEmit: true, skipLibCheck: true, strict: true, customConditions: ['source'],
        types: ['vite/client'],
    });
    const diagnostics = ts.getPreEmitDiagnostics(program);
    assert.equal(diagnostics.length, 0, ts.formatDiagnosticsWithColorAndContext(diagnostics, {
        getCurrentDirectory: () => root, getCanonicalFileName: name => name, getNewLine: () => '\n',
    }));
    // Even with the host source condition, installed packages resolve only to their published dist exports.
    const result = await build({ configFile: false, root: temp, logLevel: 'warn', resolve: { conditions: ['source', 'module', 'browser'] }, build: { write: false, minify: false } });
    const chunks = (Array.isArray(result) ? result : [result]).flatMap(item => item.output).filter(item => item.type === 'chunk');
    assert.ok(chunks.some(chunk => Object.keys(chunk.modules).some(file => file.includes('/@agentstart/chat/dist/'))));
    if (hasDrama) assert.ok(chunks.some(chunk => Object.keys(chunk.modules).some(file => file.includes('/@agentstart/module-short-drama/dist/'))));
    assert.ok(!chunks.some(chunk => Object.keys(chunk.modules).some(file => /\/(packages|modules)\/[^/]+\/src\//.test(file))));
    console.log('Verified package exports, shared SDK Context, and source-free installed package consumption (types, JS and CSS).');
} finally { await rm(temp, { recursive: true, force: true }); }
