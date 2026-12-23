import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';
const root = fileURLToPath(new URL('../', import.meta.url));
async function files(dir) {
    const entries = await readdir(dir, { withFileTypes: true });
    return (await Promise.all(entries.map(entry => entry.isDirectory() ? files(path.join(dir, entry.name)) : path.join(dir, entry.name)))).flat();
}
const folders = [];
for (const group of ['packages', 'modules']) {
    const entries = await readdir(path.join(root, group), { withFileTypes: true }).catch(error => {
        if (error.code === 'ENOENT' && group === 'modules') return [];
        throw error;
    });
    folders.push(...entries.filter(item => item.isDirectory()).map(item => path.join(root, group, item.name)));
}
const packages = await Promise.all(folders.map(async folder => ({ folder, ...JSON.parse(await readFile(path.join(folder, 'package.json'), 'utf8')) })));
const byName = new Map(packages.map(pkg => [pkg.name, pkg]));
const violations = [];
for (const pkg of packages) {
    for (const file of await files(path.join(pkg.folder, 'src'))) {
        if (!/\.tsx?$/.test(file)) continue;
        const source = ts.createSourceFile(file, await readFile(file, 'utf8'), ts.ScriptTarget.Latest, true);
        const check = node => {
            let specifier;
            if ((ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) && node.moduleSpecifier && ts.isStringLiteral(node.moduleSpecifier)) specifier = node.moduleSpecifier.text;
            if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword && node.arguments[0] && ts.isStringLiteral(node.arguments[0])) specifier = node.arguments[0].text;
            let reason;
            if (specifier?.startsWith('.') && !path.resolve(path.dirname(file), specifier).startsWith(pkg.folder + path.sep)) reason = 'relative import crosses a package boundary';
            if (specifier?.startsWith('@agentstart/')) {
                const name = specifier.split('/').slice(0, 2).join('/');
                const target = byName.get(name);
                const subpath = specifier === name ? '.' : './' + specifier.slice(name.length + 1);
                if (!target?.exports[subpath]) reason = 'package subpath is not public';
                if (!pkg.peerDependencies?.[name] && name !== pkg.name) reason = 'workspace dependency must be declared as a peer';
                if (pkg.name === '@agentstart/sdk' && name !== pkg.name) reason = 'SDK must not depend on implementations';
                if ((pkg.name.startsWith('@agentstart/module-') || pkg.name === '@agentstart/chat') && name === '@agentstart/runtime') reason = 'business packages must not depend on the workbench runtime';
                if (pkg.name.startsWith('@agentstart/module-') && name.startsWith('@agentstart/module-') && name !== pkg.name && !pkg.agentstart?.dependsOn?.includes(target?.agentstart?.id)) reason = 'cross-module dependency must be declared in dependsOn';
            }
            if (specifier?.startsWith('virtual:')) reason = 'only applications may import virtual product installation lists';
            if (reason) violations.push(`${path.relative(root, file)} → ${specifier}: ${reason}`);
            ts.forEachChild(node, check);
        };
        check(source);
    }
}
// Fail cycles across package peers, which can otherwise duplicate runtime contexts or break declaration builds.
const visited = new Set(), visiting = new Set();
function visit(pkg) {
    if (visiting.has(pkg.name)) { violations.push(`Circular package dependency: ${pkg.name}`); return; }
    if (visited.has(pkg.name)) return;
    visiting.add(pkg.name);
    for (const name of Object.keys(pkg.peerDependencies ?? {})) if (byName.has(name)) visit(byName.get(name));
    visiting.delete(pkg.name); visited.add(pkg.name);
}
packages.forEach(visit);
if (violations.length) { console.error(violations.join('\n')); process.exitCode = 1; }
else console.log(`Package boundaries passed (${packages.length} packages).`);
