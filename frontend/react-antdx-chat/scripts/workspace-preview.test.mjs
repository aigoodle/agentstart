import assert from 'node:assert/strict';
import { test } from 'node:test';
import { previewOptions } from '../tooling/module-build/dev-module.mjs';

const chat = { id: 'chat' };
const features = [{ id: 'tasks', dependsOn: ['chat'] }, { id: 'projects', dependsOn: ['tasks'] }];
const orders = { id: 'orders', dependsOn: ['stock', 'projects'] };
const modules = [chat, orders, { id: 'stock' }, { id: 'short-drama' }];

test('module preview follows dependency chains through installed modules and built-in features', () => {
    const { args, env } = previewOptions(['--module', 'orders', '--port', '5800'], modules, features);
    assert.deepEqual(args, ['--port', '5800']);
    assert.equal(env.VITE_PREVIEW_MODULE, 'orders');
    assert.deepEqual(new Set(env.WORKSPACE_MODULES.split(',')), new Set(['orders', 'stock', 'projects', 'tasks', 'chat']));
    assert.equal(previewOptions(['--module=projects'], modules, features).env.WORKSPACE_MODULES, 'projects,tasks,chat');
    assert.equal(previewOptions(['stock'], modules, features).env.WORKSPACE_MODULES, 'stock');
});

test('preview defaults to short drama, then the first installed business module, then chat', () => {
    assert.equal(previewOptions([], modules, features).env.VITE_PREVIEW_MODULE, 'short-drama');
    assert.equal(previewOptions([], modules.slice(0, -1), features).env.VITE_PREVIEW_MODULE, 'orders');
    assert.deepEqual(previewOptions(['--host', '127.0.0.1'], [chat], features), {
        args: ['--host', '127.0.0.1'],
        env: { WORKSPACE_MODULES: 'chat', VITE_PREVIEW_MODULE: 'chat' },
    });
});

test('preview rejects invalid module arguments and missing dependencies before starting Vite', () => {
    assert.throws(() => previewOptions(['--module'], modules, features), /Missing --module/);
    assert.throws(() => previewOptions(['--module', 'unknown'], modules, features), /Unknown module: unknown/);
    assert.throws(() => previewOptions(['orders'], [chat, orders], features), /Unknown module: stock/);
});
