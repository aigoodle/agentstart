import assert from 'node:assert/strict';
import { afterEach, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

const root = fileURLToPath(new URL('../packages/', import.meta.url));
const entry = root + 'invocation-test.js';
const [{ output }] = await build({
    configFile: false, envFile: false, logLevel: 'silent',
    resolve: { conditions: ['source', 'module', 'browser'] },
    plugins: [{
        name: 'invocation-contract', enforce: 'pre',
        resolveId(id) { if (id === entry) return id; },
        load(id) {
            if (id === entry) return ['sdk/src/invocation', 'sdk/src/submission', 'client/src/useInvocation',
                'client/src/chat-response', 'client/src/application-chat']
                .map(name => 'export * from ' + JSON.stringify(root + name + '.ts') + ';').join('\n');
        },
    }],
    build: { write: false, lib: { entry, formats: ['es'] } },
});
const api = await import('data:text/javascript;base64,' + Buffer.from(output[0].code).toString('base64'));
const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

const config = {
    mode: 'configured', schemaVersion: 1, revision: 'draft-7',
    fields: [
        { name: 'duration', label: '时长', type: 'number', control: 'select', order: 2, defaultValue: 5,
            options: [5, 8, 10].map(value => ({ value, label: value + ' 秒' })) },
        { name: 'videoModel', label: '视频模型', type: 'string', control: 'model', order: 1, required: true,
            options: [{ label: '标准', value: 'standard' }, { label: '高清', value: 'quality' }] },
        { name: 'level', label: '增强', type: 'number', control: 'number', order: 3, min: 0, max: 10, defaultValue: 2 },
        { name: 'mark', label: '水印', type: 'boolean', control: 'switch', order: 4, defaultValue: true },
        { name: 'note', label: '备注', type: 'string', control: 'text', order: 5, maxLength: 4, placement: 'more' },
    ],
};
test('configured fields, revision and labels survive an immutable message round-trip without leaking editor data', () => {
    const current = api.parseInvocationConfig(config);
    const values = api.invocationValues(current.fields, { videoModel: 'quality', duration: 8, mark: false, level: 0, sampleId: 'private' });
    const submission = api.invocationSubmission(current, values, 'text-to-video');
    const sent = api.createMessageData({ businessId: 'studio-video', ...submission });
    values.duration = 10;
    const saved = api.normalizeMessageData(JSON.stringify(sent));
    assert.deepEqual(saved.parameters, { videoModel: 'quality', duration: 8, mark: false, level: 0 });
    assert.equal(saved.configRevision, 'draft-7');
    assert.equal(saved.entry, 'text-to-video');
    assert.deepEqual(saved.display.tags.map(item => item.value), ['高清', '8 秒', '0', '关闭']);
});
test('invalid or retired choices are shown as validation errors, not replaced silently', () => {
    const { fields } = config;
    const model = { videoModel: 'standard' };
    assert.match(api.invocationError(fields, api.invocationValues(fields)), /视频模型/);
    assert.match(api.invocationError(fields, api.invocationValues(fields, { videoModel: 'retired' })), /重新选择/);
    assert.match(api.invocationError(fields, { ...model, duration: '8' }), /类型/);
    assert.match(api.invocationError(fields, { ...model, duration: 7 }), /重新选择/);
    assert.match(api.invocationError(fields, { ...model, level: 11 }), /不能大于/);
    assert.match(api.invocationError(fields, { ...model, note: '12345' }), /最多/);
    assert.equal(api.invocationError(fields, { ...model, note: '海浪🌊' }), undefined);
    assert.match(api.invocationError(fields, { ...model, note: '海浪🌊🌊' }), /最多/);
    assert.throws(() => api.parseInvocationConfig({ ...config, fields: [{ ...fields[1], options: [] }] }), /暂无可用/);
    assert.throws(() => api.parseInvocationConfig({ ...config, schemaVersion: 2 }), /格式/);
    assert.deepEqual(api.parseInvocationConfig({ mode: 'legacy' }), { mode: 'legacy' });
    const empty = api.parseInvocationConfig({ ...config, fields: [] });
    assert.deepEqual(api.invocationSubmission(empty, { duration: 8 }).parameters, {});
});
test('config GET routes use the exact chat target with optional entry, draft workflow and no shared caching', async () => {
    const base = '/chatapi/agent-start';
    assert.equal(api.invocationUrl(api.applicationEndpoint('a/b'), 'image-to-video'),
        base + '/internal/apps/by-code/a%2Fb/invocation-config?entry=image-to-video');
    assert.equal(api.invocationUrl(api.applicationEndpoint('x', '52')), base + '/internal/apps/52/invocation-config');
    assert.equal(api.invocationUrl(base + '/v1/chat/completions'), base + '/v1/invocation-config');
    const url = api.invocationUrl(base + '/console/apps/52/debug/chat/completions', undefined, 'v 2');
    assert.equal(url, base + '/console/apps/52/debug/invocation-config?workflow_id=v+2');
    globalThis.fetch = async (path, options) => {
        assert.equal(path, url);
        assert.equal(options.cache, 'no-store');
        return Response.json({ code: 'ok', data: config });
    };
    assert.equal((await api.loadInvocation(url, new AbortController().signal)).fields[0].name, 'videoModel');
    globalThis.fetch = async () => Response.json({ code: 'forbidden', message: '禁止访问' }, { status: 403 });
    await assert.rejects(api.loadInvocation(url, new AbortController().signal), /禁止访问/);
});
test('JSON and SSE invalidations identify the target and never repeat model requests', async () => {
    let calls = 0;
    const invalidated = [];
    const stop = api.onInvocationChanged((url, message) => invalidated.push({ url, message }));
    try {
        globalThis.fetch = async () => ++calls === 1 ? Response.json({ code: 'config_changed' }, { status: 409 })
            : new Response('event: error\ndata: {"data":{"code":"model_unavailable"}}\n\n', { headers: { 'Content-Type': 'text/event-stream' } });
        const req = { appCode: 'text2video', signal: new AbortController().signal, query: '海浪' };
        await assert.rejects(api.invokeApplication(req), /更新/);
        await assert.rejects(api.invokeApplication(req), /模型/);
        assert.equal(calls, 2);
        assert.deepEqual(invalidated.map(item => item.url), [api.applicationEndpoint(req.appCode), api.applicationEndpoint(req.appCode)]);
    } finally { stop(); }
});
