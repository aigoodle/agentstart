import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import type { Plugin } from 'vite';

const virtualId = 'virtual:workspace-modules';
export interface ModuleInstallation { id: string; package?: string; entry?: string; dependsOn?: string[] }
/** Read a product's explicit installation list; packages themselves have no knowledge of the shell. */
export function workspaceModules(root: string, env: Record<string, string>): Plugin {
    const config = path.join(root, 'apps/workbench/modules.json');
    const featuresConfig = path.join(root, 'apps/workbench/features.json');
    const features = JSON.parse(readFileSync(featuresConfig, 'utf8')) as ModuleInstallation[];
    const installed = JSON.parse(readFileSync(config, 'utf8')) as ModuleInstallation[];
    const packages = installed.filter(item => !item.entry);
    const manifests = [...features, ...installed];
    const core = [...features.map(item => item.id), 'chat'];
    const entries = new Map<string, string>();
    const require = createRequire(path.join(root, 'apps/workbench/package.json'));
    const directories = new Map<string, string>();
    const ids = new Set<string>();
    for (const item of manifests) {
        if (!item.id || ids.has(item.id)) throw new Error(`Duplicate or empty module installation: ${item.id}`);
        ids.add(item.id);
        if (item.entry) {
            const builtin = features.includes(item);
            const entry = path.resolve(path.dirname(config), item.entry);
            const parent = path.join(path.dirname(config), builtin ? 'src/features' : 'product/modules');
            const dir = path.join(parent, item.id);
            if (item.package || !/^[a-z][a-z0-9-]*$/.test(item.id) ||
                !entry.startsWith(dir + path.sep) || !existsSync(entry))
                throw new Error(`Invalid workspace entry: ${item.id}`);
            if (!builtin) directories.set(item.id, dir);
            entries.set(item.id, entry);
            continue;
        }
        if (!item.package || features.includes(item)) throw new Error(`Missing module package: ${item.id}`);
        const metadataPath = require.resolve(`${item.package}/package.json`);
        directories.set(item.id, path.dirname(metadataPath));
        const metadata = JSON.parse(readFileSync(metadataPath, 'utf8'));
        if (metadata.name !== item.package || metadata.agentstart?.id !== item.id || JSON.stringify(metadata.agentstart?.dependsOn ?? []) !== JSON.stringify(item.dependsOn ?? [])) {
            throw new Error(`Module installation metadata differs from package: ${item.id}`);
        }
    }
    const parse = (value?: string) => value?.split(',').map(id => id.trim()).filter(Boolean) ?? [];
    const included = parse(env.WORKSPACE_MODULES), excluded = parse(env.WORKSPACE_EXCLUDE_MODULES);
    for (const id of [...included, ...excluded]) if (!ids.has(id)) throw new Error(`Unknown workspace module: ${id}`);
    for (const id of core) if (excluded.includes(id)) throw new Error(`Cannot exclude core workspace module: ${id}`);
    const selected = manifests.filter(item => (!included.length || [...core, ...included].includes(item.id)) && !excluded.includes(item.id));
    const visited = new Set<string>(), visiting = new Set<string>();
    function visit(id: string) {
        if (visiting.has(id)) throw new Error(`Circular workspace module dependency: ${id}`);
        if (visited.has(id)) return;
        const item = selected.find(item => item.id === id);
        if (!item) throw new Error(`Missing workspace module dependency: ${id}`);
        visiting.add(id); item.dependsOn?.forEach(visit); visiting.delete(id); visited.add(id);
    }
    [...core, ...selected.map(item => item.id)].forEach(visit);
    const moduleDir = (id: string) => directories.get(id)!.replaceAll(path.sep, '/') + '/';
    return {
        name: 'workspace-modules',
        configureServer(server) {
            let timer: ReturnType<typeof setTimeout> | undefined;
            const refresh = (file: string) => {
                if (![config, featuresConfig].includes(file) && !packages.some(item => file.replaceAll(path.sep, '/') === `${moduleDir(item.id)}package.json`)) return;
                clearTimeout(timer);
                timer = setTimeout(() => { void server.restart().catch(error => server.config.logger.error(String(error))); }, 100);
            };
            // Linked packages live outside the Vite root. Watch their source directories so
            // creating a previously missing import invalidates the resolver's cached miss.
            const sources = packages.filter(item => selected.includes(item)).map(item => `${moduleDir(item.id)}src`);
            const manifests = packages.map(item => `${moduleDir(item.id)}package.json`);
            server.watcher.add([config, featuresConfig, ...manifests, ...sources].filter(existsSync));
            server.watcher.on('change', refresh);
            server.httpServer?.once('close', () => { clearTimeout(timer); server.watcher.off('change', refresh); });
        },
        generateBundle(_options, bundle) {
            const omitted = installed.filter(item => !selected.includes(item)).map(item => moduleDir(item.id));
            for (const output of Object.values(bundle)) {
                if (output.type !== 'chunk') continue;
                for (const id of Object.keys(output.modules)) {
                    if (omitted.some(dir => id.replaceAll(path.sep, '/').startsWith(dir))) this.error(`Excluded workspace module imported by shipped code: ${id}`);
                }
            }
        },
        resolveId: id => id === virtualId ? '\0' + virtualId : undefined,
        load(id) {
            if (id !== '\0' + virtualId) return;
            const imports = selected.map((item, i) =>
                `import m${i} from ${JSON.stringify(entries.get(item.id) ?? item.package)};`);
            const list = selected.map((_, i) => 'm' + i);
            // Local entries do not have a package.json to validate during resolution.
            selected.forEach((item, i) => {
                if (!item.entry || features.includes(item)) return;
                const expected = JSON.stringify([item.id, item.dependsOn ?? []]);
                imports.push(`if (JSON.stringify([m${i}.id, m${i}.dependsOn ?? []]) !== ${JSON.stringify(expected)})`,
                    `throw new Error("Invalid product module metadata: ${item.id}");`);
            });
            return imports.join('\n') + `\nexport default [${list.join(',')}];`;
        },
    };
}
