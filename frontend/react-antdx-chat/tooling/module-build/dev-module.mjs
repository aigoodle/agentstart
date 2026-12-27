import { spawn } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export function previewOptions(argv, modules, features) {
    const args = [...argv];
    const option = args.findIndex(arg => arg === '--module' || arg.startsWith('--module='));
    let id;
    if (option >= 0) {
        id = args[option] === '--module' ? args.splice(option, 2)[1] : args.splice(option, 1)[0].slice('--module='.length);
        if (!id || id.startsWith('-')) throw new Error('Missing --module value');
    } else if (args.length && !args[0].startsWith('-')) {
        id = args.shift();
    }
    id ??= modules.find(item => item.id === 'short-drama')?.id
        ?? modules.find(item => item.id !== 'chat')?.id
        ?? 'chat';

    const available = new Map([...features, ...modules].map(item => [item.id, item]));
    const selected = new Set();
    function include(name) {
        if (selected.has(name)) return;
        const module = available.get(name);
        if (!module) throw new Error(`Unknown module: ${name}`);
        selected.add(name);
        module.dependsOn?.forEach(include);
    }
    include(id);
    return { args, env: { WORKSPACE_MODULES: [...selected].join(','), VITE_PREVIEW_MODULE: id } };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
    const readManifest = name => JSON.parse(readFileSync(new URL(`../../apps/workbench/${name}.json`, import.meta.url), 'utf8'));
    const { args, env } = previewOptions(process.argv.slice(2), readManifest('modules'), readManifest('features'));
    const child = spawn('pnpm', ['--filter', '@agentstart/module-playground', 'dev', ...args], {
        stdio: 'inherit', env: { ...process.env, ...env },
    });
    child.on('exit', code => { process.exitCode = code ?? 1; });
}
