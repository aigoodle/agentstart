import { afterEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

// Bundle the same client and storage helpers the editor uses, without running a dev server.
const [{ output }] = await build({
    configFile: false, logLevel: 'silent', resolve: { conditions: ['source', 'browser', 'module'] },
    build: { write: false, minify: false, lib: {
        entry: fileURLToPath(new URL('../modules/digital-human/src/materials.ts', import.meta.url)), formats: ['es'],
    } },
});
const api = await import(`data:text/javascript;base64,${Buffer.from(output[0].code).toString('base64')}`);
const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; delete globalThis.Image; delete globalThis.FileReader; delete globalThis.window; });
const ok = data => Response.json({ code: 'ok', data });
const signal = new AbortController().signal;
const id = '2132734278771773441';
const base = '/chatapi/agent-start/digital-human/materials';
const portrait = { id, kind: 'image', status: 'READY', filename: '旅拍.jpg', mimeType: 'image/jpeg' };
const file = new File(['portrait'], '旅拍.jpg', { type: 'image/jpeg' });
function mockPhoto() {
    globalThis.Image = class { async decode() {} };
    globalThis.FileReader = class { readAsDataURL() { this.result = 'data:image/jpeg;base64,AAAA'; this.onload(); } };
}

test('only shows ready portrait formats, ignoring generated frames and non-images', async () => {
    globalThis.fetch = async path => {
        assert.equal(path, '/chatapi/agent-start/artifacts?limit=100&offset=100');
        return ok([portrait, { ...portrait, status: 'FAILED' }, { ...portrait, source: 'digital-human-frame' },
            { ...portrait, mimeType: 'image/svg+xml' }, { ...portrait, kind: 'video' }]);
    };
    assert.deepEqual(await api.listMaterials('artifacts', 100, '', signal), { items: [{ artifactId: id, name: '旅拍' }], next: null });
});

test('search, upsert and removal are authenticated and never delete the original', async () => {
    globalThis.window = { localStorage: { getItem: () => JSON.stringify({ token: 'Bearer test-materials' }) } };
    const requests = [];
    globalThis.fetch = async (path, init) => {
        assert.equal(init.headers.Authorization, 'Bearer test-materials');
        requests.push([path, init.method, init.body]);
        return ok(init.method ? {} : Array(12).fill({ artifactId: id, name: '旅行' }));
    };
    assert.equal((await api.listMaterials('mine', 12, ' 旅 & 拍 ', signal)).next, 24);
    assert.throws(() => api.saveMaterial({ artifactId: id, name: '  ' }), /名称/);
    await api.saveMaterial({ artifactId: id, name: ' 旅行 ', url: 'must-not-send' });
    await api.removeMaterial(id);
    assert.deepEqual(requests, [[`${base}?limit=12&offset=12&q=%E6%97%85+%26+%E6%8B%8D`, undefined, undefined],
        [`${base}/${id}`, 'PUT', '{"name":"旅行"}'], [`${base}/${id}`, 'DELETE', undefined]]);
});

test('invalid files, failed image decoding and cancellation stop before storage', async () => {
    let count = 0;
    globalThis.fetch = async () => { count++; return ok({}); };
    await assert.rejects(api.uploadPortrait({type: 'image/png', size: 5 * 1024 * 1024 + 1}), /5 MB/);
    await assert.rejects(api.uploadPortrait({type: 'image/svg+xml', size: 1}), /JPG/);
    await assert.rejects(api.uploadPortrait(file, AbortSignal.abort()), { name: 'AbortError' });
    mockPhoto();
    globalThis.Image = class { async decode() { throw new Error('bad image'); } };
    await assert.rejects(api.uploadPortrait(file), /图片已损坏/);
    assert.equal(count, 0);
});

test('stores a portrait once, waits for readiness and checks returned identity', async () => {
    mockPhoto();
    const calls = [];
    const image = { artifactId: id, status: 'READY', kind: 'image', mimeType: 'image/jpeg', url: api.portraitSource(id) };
    globalThis.fetch = async (path, options) => {
        calls.push(path);
        if (options.method === 'POST') {
            assert.equal(JSON.parse(options.body).source, 'digital-human-portrait');
            return ok({ ...portrait, status: 'PENDING' });
        }
        return ok(path.endsWith('/file') ? image : portrait);
    };
    assert.deepEqual(await api.uploadPortrait(file, signal), image);
    assert.deepEqual(calls, ['', `/${id}`, `/${id}/file`].map(part => `/chatapi/agent-start/artifacts${part}`));
    globalThis.fetch = async (_, init) => ok(init.method === 'POST' ? portrait : { ...image, artifactId: '4' });
    await assert.rejects(api.uploadPortrait(file), /有效的人物图片/);
    globalThis.fetch = async () => ok({ ...portrait, status: 'FAILED' });
    await assert.rejects(api.uploadPortrait(file), /存储失败/);
});
