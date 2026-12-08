import { readFileSync, readdirSync, mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { build } from 'vite';
import ts from 'typescript';
import tailwindcss from '@tailwindcss/vite';
const root = process.cwd();
const pkg = JSON.parse(readFileSync(path.join(root, 'package.json'), 'utf8'));
const entry = {};
for (const [key, value] of Object.entries(pkg.exports)) {
    if (key.endsWith('.css') || typeof value !== 'object') continue;
    entry[key === '.' ? 'index' : key.slice(2)] = path.join(root, value.source);
}
if (pkg.exports['./style.css']) {
    const styleEntry = path.join(root, 'node_modules/.tmp/package-styles.mjs');
    mkdirSync(path.dirname(styleEntry), { recursive: true });
    writeFileSync(styleEntry, `import ${JSON.stringify(path.join(root, 'src/style.css'))};`);
    entry._styles = styleEntry;
}
const external = id => Object.keys(pkg.peerDependencies ?? {}).some(dep => id === dep || id.startsWith(dep + '/'));
await build({
    configFile: false, root, plugins: [tailwindcss()],
    build: {
        emptyOutDir: true, lib: { entry, formats: ['es'], fileName: (_format, name) => `${name}.js`, cssFileName: 'style' },
        rolldownOptions: { external }, minify: false,
    },
});
function sources(dir) {
    return readdirSync(dir, { withFileTypes: true }).flatMap(item => item.isDirectory() ? sources(path.join(dir, item.name)) : /\.tsx?$/.test(item.name) ? [path.join(dir, item.name)] : []);
}
mkdirSync(path.join(root, 'dist'), { recursive: true });
const configPath = path.join(root, 'tsconfig.json');
const config = ts.readConfigFile(configPath, ts.sys.readFile);
const parsed = ts.parseJsonConfigFileContent(config.config, ts.sys, root);
const program = ts.createProgram(sources(path.join(root, 'src')), {
    ...parsed.options, noEmit: false, declaration: true, emitDeclarationOnly: true,
    customConditions: [], rootDir: path.join(root, 'src'), outDir: path.join(root, 'dist'),
});
const result = program.emit();
const diagnostics = [...ts.getPreEmitDiagnostics(program), ...result.diagnostics];
if (diagnostics.length) {
    process.stderr.write(ts.formatDiagnosticsWithColorAndContext(diagnostics, {
        getCurrentDirectory: () => root, getCanonicalFileName: name => name, getNewLine: () => '\n',
    }));
    process.exitCode = 1;
}
