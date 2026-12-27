import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';

const json = async file => JSON.parse(await readFile(file, 'utf8'));
async function files(dir) {
    const entries = await readdir(dir, { withFileTypes: true });
    return (await Promise.all(entries.map(entry => entry.isDirectory() ? files(path.join(dir, entry.name)) : path.join(dir, entry.name)))).flat();
}
async function folders(dir, optional = false) {
    const entries = await readdir(dir, { withFileTypes: true }).catch(error => {
        if (error.code === 'ENOENT' && optional) return [];
        throw error;
    });
    return entries.filter(item => item.isDirectory()).map(item => path.join(dir, item.name));
}

function importSpecifier(node) {
    if ((ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) && node.moduleSpecifier && ts.isStringLiteral(node.moduleSpecifier)) return node.moduleSpecifier.text;
    if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword && node.arguments[0] && ts.isStringLiteralLike(node.arguments[0])) return node.arguments[0].text;
    if (ts.isImportTypeNode(node) && ts.isLiteralTypeNode(node.argument) && ts.isStringLiteral(node.argument.literal)) return node.argument.literal.text;
}

function violation(pkg, file, specifier, byName) {
    if (specifier.startsWith('.') || path.isAbsolute(specifier)) {
        const target = path.resolve(path.dirname(file), specifier);
        if (target !== pkg.folder && !target.startsWith(pkg.folder + path.sep)) return 'import crosses a package boundary';
    }
    if (specifier.startsWith('virtual:')) return 'only applications may import virtual product installation lists';
    if (!specifier.startsWith('@agentstart/')) return;
    const name = specifier.split('/').slice(0, 2).join('/');
    const target = byName.get(name);
    const business = pkg.local || pkg.name.startsWith('@agentstart/module-');
    if (pkg.name === '@agentstart/sdk' && name !== pkg.name) return 'SDK must not depend on implementations';
    if ((business || pkg.name === '@agentstart/chat') && name === '@agentstart/runtime') return 'business packages must not depend on the workbench runtime';
    if (pkg.local) {
        if (!pkg.dependencies?.[name]) return 'workspace dependency must be declared by the workbench app';
    } else if (!pkg.peerDependencies?.[name] && name !== pkg.name) return 'workspace dependency must be declared as a peer';
    const subpath = specifier === name ? '.' : './' + specifier.slice(name.length + 1);
    if (!target?.exports?.[subpath]) return 'package subpath is not public';
    if (business && name.startsWith('@agentstart/module-') && name !== pkg.name && !pkg.agentstart?.dependsOn?.includes(target.agentstart?.id)) {
        return 'cross-module dependency must be declared in dependsOn';
    }
}

export async function checkModuleBoundaries(root) {
    const packageFolders = [...await folders(path.join(root, 'packages')), ...await folders(path.join(root, 'modules'), true)];
    const packages = await Promise.all(packageFolders.map(async folder => ({ folder, ...await json(path.join(folder, 'package.json')) })));
    const byName = new Map(packages.map(pkg => [pkg.name, pkg]));

    // Local modules share the app's package dependencies but declare their own business dependencies.
    const app = path.join(root, 'apps/workbench');
    const { dependencies } = await json(path.join(app, 'package.json'));
    const installations = await json(path.join(app, 'modules.json'));
    const localModules = (await folders(path.join(app, 'product/modules'), true)).map(folder => ({
        folder, local: true, dependencies,
        agentstart: installations.find(item => item.entry && item.id === path.basename(folder)),
    }));
    const violations = [];
    for (const pkg of [...packages, ...localModules]) {
        for (const file of await files(pkg.local ? pkg.folder : path.join(pkg.folder, 'src'))) {
            if (!/\.[cm]?[jt]sx?$/.test(file)) continue;
            const source = ts.createSourceFile(file, await readFile(file, 'utf8'), ts.ScriptTarget.Latest, true);
            const check = node => {
                const specifier = importSpecifier(node);
                const reason = specifier && violation(pkg, file, specifier, byName);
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
    return { violations, packageCount: packages.length, localCount: localModules.length };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
    const { violations, packageCount, localCount } = await checkModuleBoundaries(fileURLToPath(new URL('../', import.meta.url)));
    if (violations.length) { console.error(violations.join('\n')); process.exitCode = 1; }
    else console.log(`Package boundaries passed (${packageCount} packages, ${localCount} product modules).`);
}
