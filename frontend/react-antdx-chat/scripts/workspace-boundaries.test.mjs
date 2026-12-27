import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { checkModuleBoundaries } from './check-module-boundaries.mjs';

test('product modules use app dependencies and stay inside their own source folder', async t => {
    const root = await mkdtemp(path.join(tmpdir(), 'boundaries-'));
    t.after(() => rm(root, { recursive: true, force: true }));
    const put = async (file, value) => {
        await mkdir(path.dirname(path.join(root, file)), { recursive: true });
        await writeFile(path.join(root, file), typeof value === 'string' ? value : JSON.stringify(value));
    };
    const app = 'apps/workbench';
    const orders = { id: 'orders', entry: './product/modules/orders/index.tsx' };
    await put('packages/sdk/package.json', { name: '@agentstart/sdk', exports: { './modules': './src/modules.ts' } });
    await put('packages/sdk/src/modules.ts', 'export type WorkspaceModule = unknown');
    await put(`${app}/package.json`, { dependencies: { '@agentstart/sdk': 'workspace:*', '@agentstart/module-erp': 'workspace:*' } });
    await put(`${app}/modules.json`, [orders]);
    await put(`${app}/${orders.entry}`, "import type { WorkspaceModule } from '@agentstart/sdk/modules'; import('./views/Page')");
    const page = `${app}/product/modules/orders/views/Page.tsx`;
    await put(page, "export { default } from '../Table'");
    assert.deepEqual(await checkModuleBoundaries(root), { violations: [], packageCount: 1, localCount: 1 });

    const erp = { id: 'erp', package: '@agentstart/module-erp' };
    await put('modules/erp/package.json', { name: erp.package, agentstart: { id: erp.id }, exports: { './components': './src/components.ts' } });
    await put('modules/erp/src/components.ts', 'export const Table = null');
    await put(`${app}/modules.json`, [orders, erp]);
    await put(page, `
        import '../../../../src/features/home/Page';
        export * from '../../other/Page';
        import('@agentstart/runtime');
        import 'virtual:workspace-modules';
        type Hidden = import('@agentstart/sdk/src/modules').Hidden;
        import '@agentstart/ui';
        export { Table } from '@agentstart/module-erp/components';
    `);
    const { violations } = await checkModuleBoundaries(root);
    assert.equal(violations.length, 7);
    for (const message of ['features/home/Page', 'other/Page', 'workbench runtime', 'virtual:workspace-modules',
        'package subpath is not public', 'declared by the workbench app', 'declared in dependsOn']) {
        assert.ok(violations.some(issue => issue.includes(message)), violations.join('\n'));
    }
    await put(`${app}/modules.json`, [{ ...orders, dependsOn: ['erp'] }, erp]);
    await put(page, "export { Table } from '@agentstart/module-erp/components'");
    assert.deepEqual((await checkModuleBoundaries(root)).violations, []);
});
