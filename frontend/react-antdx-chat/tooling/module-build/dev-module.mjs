import { spawn } from 'node:child_process';
import { readFileSync } from 'node:fs';
const args = process.argv.slice(2);
const option = args.indexOf('--module');
const id = option >= 0 ? args.splice(option, 2)[1] : args.shift();
const modules = JSON.parse(readFileSync(new URL('../../apps/workbench/modules.json', import.meta.url), 'utf8'));
const selected = new Set();
function include(id) {
    if (selected.has(id)) return;
    const module = modules.find(item => item.id === id);
    if (!module) throw new Error(`Unknown module: ${id}`);
    selected.add(id); module.dependsOn?.forEach(include);
}
include(id ?? 'short-drama');
const child = spawn('pnpm', ['--filter', '@agentstart/module-playground', 'dev', ...args], {
    stdio: 'inherit', env: { ...process.env, WORKSPACE_MODULES: [...selected].join(','), VITE_PREVIEW_MODULE: id ?? 'short-drama' },
});
child.on('exit', code => { process.exitCode = code ?? 1; });
