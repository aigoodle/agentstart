import { afterEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

const [{ output }] = await build({
    configFile: false, logLevel: 'silent', envFile: false,
    resolve: { conditions: ['source', 'browser', 'module'] },
    build: { write: false, minify: false, lib: {
        entry: fileURLToPath(new URL('../modules/digital-human/src/chat-media.ts', import.meta.url)), formats: ['es'],
    } },
});
const api = await import('data:text/javascript;base64,' + Buffer.from(output[0].code).toString('base64'));
const original = globalThis.fetch;
afterEach(() => { globalThis.fetch = original; delete globalThis.Image; delete globalThis.FileReader; delete globalThis.window; });
const ok = data => Response.json({ code: 'ok', data });
const portrait = { artifactId: '101', key: '101', kind: 'image', name: '讲解员', origin: '成果库', role: 'portrait' };
const product = { file: new File(['image'], '新品.jpg', { type: 'image/jpeg' }), key: 'photo', kind: 'image',
    preview: 'blob:test', name: '新品.jpg', origin: '粘贴', role: 'product' };
const source = { file: new File(['video'.repeat(20)], '源片&1.mp4', { type: 'video/mp4' }), key: 'movie', kind: 'video',
    preview: 'blob:movie', name: '源片&1.mp4', origin: '本地上传', role: 'source' };
const stored = (id, kind) => ({ status: 'READY', kind, artifactId: id, filename: 'sample', byteSize: 100,
    mimeType: kind === 'video' ? 'video/mp4' : 'image/jpeg', url: '/agent-start/artifacts/' + id + '/content' });
const signal = new AbortController().signal;
const videoUrl = '/chatapi/agent-start/digital-human/video?filename=' + encodeURIComponent(source.file.name);

test('three local, pasted and library materials produce ordered roles and only durable references', async () => {
    globalThis.Image = class { async decode() {} };
    globalThis.FileReader = class { readAsDataURL() { this.result = 'data:image/jpeg;base64,AAAA'; this.onload(); } };
    globalThis.window = { localStorage: { getItem: () => JSON.stringify({ token: 'Bearer local-test' }) } };
    const calls = [];
    globalThis.fetch = async (path, init) => {
        assert.equal(init.headers.Authorization, 'Bearer local-test');
        calls.push(path);
        if (path.endsWith('/101/file')) return ok(stored('101', 'image'));
        if (path.endsWith('/artifacts')) {
            assert.equal(JSON.parse(init.body).source, 'digital-human-chat');
            return ok({ id: '102', status: 'READY' });
        }
        if (path.endsWith('/102/file')) return ok(stored('102', 'image'));
        assert.equal(path, videoUrl);
        assert.equal(init.method, 'POST');
        assert.equal(init.body, source.file);
        assert.equal(init.headers['Content-Type'], 'video/mp4');
        return ok(stored('103', 'video'));
    };
    const saved = new Map();
    const result = await api.prepareChatMedia([portrait, product, source], 'fresh', saved, signal);
    assert.deepEqual(result.parameters, { fromChat: true, creationMode: 'fresh', mediaInputs: [
        { artifactId: '101', kind: 'image', role: 'portrait', name: portrait.name },
        { artifactId: '102', kind: 'image', role: 'product', name: product.name },
        { artifactId: '103', kind: 'video', role: 'source', name: source.name },
    ] });
    assert.doesNotMatch(JSON.stringify(result), /blob:|base64/);
    assert.deepEqual(result.files.map(file => file.artifactId), ['101', '102']);
    assert.equal(result.tags[3].label, '原片');
    assert.equal(result.tags[3].videoArtifactId, '103');
    assert.match(result.tags[1].value, /成果库/);
    await api.prepareChatMedia([source, product], 'literal', saved, signal);
    assert.equal(calls.length, 4, 'retry reuses the already uploaded local files');
    const empty = await api.prepareChatMedia([], 'auto', saved, signal);
    assert.deepEqual(empty.parameters.mediaInputs, []);
    assert.deepEqual(empty.files, []);
});

test('incompatible roles, duplicate selections, file size and cancellation stop before upload', async () => {
    globalThis.fetch = async () => assert.fail('unexpected upload');
    assert.throws(() => api.validateSelection([portrait, portrait]), /已添加/);
    assert.throws(() => api.validateSelection([portrait, product, source, portrait]), /3 份/);
    assert.throws(() => api.validateSelection([{ ...portrait, role: 'source' }]), /视频/);
    assert.throws(() => api.validateSelection([product, { ...source, role: 'product' }]), /各可指定/);
    assert.doesNotThrow(() => api.validateSelection([{ ...source, role: 'portrait' }, product]));
    assert.doesNotThrow(() => api.validateSelection([{ ...source, role: 'product' }, portrait]));
    assert.throws(() => api.validateLocalMedia({ type: 'image/gif', size: 99 }), /JPG/);
    assert.throws(() => api.validateLocalMedia({ type: 'image/webp', size: 5 * 1024 * 1024 + 1 }), /5 MB/);
    assert.throws(() => api.validateLocalMedia({ type: 'video/mp4', size: 25 * 1024 * 1024 + 1 }), /25 MB/);
    assert.doesNotThrow(() => api.validateLocalMedia({ type: 'video/webm', size: 2500 }));
    await assert.rejects(api.prepareChatMedia([source], 'auto', new Map(), AbortSignal.abort()), { name: 'AbortError' });
});

test('a failed, mismatched or unfinished upload does not become a chat input', async () => {
    globalThis.fetch = async () => new Response('', { status: 413 });
    await assert.rejects(api.prepareChatMedia([source], 'auto', new Map(), signal), /413/);
    globalThis.fetch = async () => ok({ ...stored('104', 'video'), status: 'PENDING' });
    await assert.rejects(api.prepareChatMedia([source], 'auto', new Map(), signal), /未就绪/);
    globalThis.fetch = async () => ok(stored('102', 'image'));
    await assert.rejects(api.prepareChatMedia([portrait], 'auto', new Map(), signal), /未就绪/);
});

test('library lists owned images and videos but hides failed uploads, unsupported files and extracted frames', async () => {
    const image = { ...stored('201', 'image'), id: '201', title: '照片' };
    const video = { ...stored('202', 'video'), id: '202', title: '原片' };
    globalThis.fetch = async () => ok([image, video, { ...image, source: 'digital-human-frame' }, { ...video, status: 'PENDING' },
        { ...image, mimeType: 'image/svg+xml' }, { ...video, byteSize: 110 * 1024 * 1024 }]);
    const { items } = await api.listChatMedia(0);
    assert.deepEqual(items.map(item => [item.artifactId, item.kind, item.role]), [['201', 'image', 'auto'], ['202', 'video', 'auto']]);
});
