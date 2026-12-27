import { existsSync, readFileSync, realpathSync, statSync } from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import type { Plugin } from 'vite';

const virtualId = 'virtual:workspace-modules';
const resolvedId = '\0' + virtualId;
export interface ModuleInstallation { id: string; package?: string; entry?: string; dependsOn?: string[] }

function readInstallations(file: string): ModuleInstallation[] {
    const items = JSON.parse(readFileSync(file, 'utf8'));
    if (!Array.isArray(items)) throw new Error(`Expected a module list in ${file}`);
    for (const item of items) {
        if (typeof item?.id !== 'string' || !item.id.trim() ||
            (item.entry !== undefined && (typeof item.entry !== 'string' || !item.entry)) ||
            (item.package !== undefined && (typeof item.package !== 'string' || !item.package)) ||
            (item.dependsOn !== undefined && (!Array.isArray(item.dependsOn) ||
                item.dependsOn.some((id: unknown) => typeof id !== 'string' || !id.trim()) ||
                new Set(item.dependsOn).size !== item.dependsOn.length))) {
            throw new Error(`Invalid module installation in ${file}: ${JSON.stringify(item)}`);
        }
    }
    return items;
}

/** Read a product's explicit installation list; packages themselves have no knowledge of the shell. */
export function workspaceModules(root: string, env: Record<string, string>): Plugin {
    root = realpathSync(root);
    const config = path.join(root, 'apps/workbench/modules.json');
    const featuresConfig = path.join(root, 'apps/workbench/features.json');
    const features = readInstallations(featuresConfig);
    const installed = readInstallations(config);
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
                !entry.startsWith(dir + path.sep) || !statSync(entry, { throwIfNoEntry: false })?.isFile() ||
                !realpathSync(entry).startsWith(dir + path.sep))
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
    for (const id of included) if (excluded.includes(id)) throw new Error(`Workspace module both selected and excluded: ${id}`);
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
    const selectedPackages = new Set(selected.flatMap(item => item.package ? [item.package] : []));
    const omitted = installed.filter(item => !selected.includes(item)).map(item => moduleDir(item.id));
    const uiStyle = path.join(root, 'packages/ui/src/style.css').replaceAll(path.sep, '/');
    return {
        name: 'workspace-modules',
        enforce: 'pre',
        configureServer(server) {
            let timer: ReturnType<typeof setTimeout> | undefined;
            const refresh = (file: string) => {
                if (![config, featuresConfig].includes(file) && !packages.some(item => file.replaceAll(path.sep, '/') === `${moduleDir(item.id)}package.json`)) return;
                clearTimeout(timer);
                timer = setTimeout(() => { void server.restart().catch(error => server.config.logger.error(String(error))); }, 100);
            };
            // Linked packages live outside the Vite root. Watch their source directories so
            // creating a previously missing import invalidates the resolver's cached miss.
            const sources = installed.filter(item => selected.includes(item))
                .map(item => item.entry ? directories.get(item.id)! : `${moduleDir(item.id)}src`);
            const manifests = packages.map(item => `${moduleDir(item.id)}package.json`);
            server.watcher.add([config, featuresConfig, ...manifests, ...sources].filter(existsSync));
            server.watcher.on('change', refresh);
            server.httpServer?.once('close', () => { clearTimeout(timer); server.watcher.off('change', refresh); });
        },
        transform(code, id) {
            if (!omitted.length || (id !== uiStyle && !id.startsWith(uiStyle + '?'))) return;
            // Tailwind scans workspace sources independently of Vite's module graph.
            const exclusions = omitted.map(dir => {
                const relative = path.relative(path.dirname(uiStyle), dir).replaceAll(path.sep, '/');
                return `@source not ${JSON.stringify(relative)};`;
            });
            return { code: [code, ...exclusions].join('\n'), map: null };
        },
        generateBundle(_options, bundle) {
            for (const output of Object.values(bundle)) {
                if (output.type !== 'chunk') continue;
                for (const id of Object.keys(output.modules)) {
                    if (omitted.some(dir => id.replaceAll(path.sep, '/').startsWith(dir))) this.error(`Excluded workspace module imported by shipped code: ${id}`);
                }
            }
        },
        resolveId(id, importer) {
            if (id === virtualId) return resolvedId;
            // Both apps consume the workbench installation. Let Vite choose source vs dist
            // using its configured export conditions, even when the playground is the root.
            if (importer === resolvedId && selectedPackages.has(id)) {
                return this.resolve(id, config, { skipSelf: true });
            }
        },
        load(id) {
            if (id !== resolvedId) return;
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
