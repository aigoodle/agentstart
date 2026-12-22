import assert from 'node:assert/strict';
import { test } from 'node:test';
import { loadRuntimeModels } from './test-runtime.mjs';
const [submission, images, history] = await loadRuntimeModels([
    'packages/sdk/src/submission.ts', 'packages/chat/src/pasted-images.ts', 'packages/sdk/src/operation-history-model.ts',
]);
const file = { artifactId: 'a'.repeat(64), filename: 'clipboard.png', kind: 'image', mimeType: 'image/png', byteSize: 123,
    status: 'READY', url: `/agent-start/artifacts/${'a'.repeat(64)}/content`, previewUrl: 'blob:temporary', downloadUrl: 'data:temporary' };
const input = { version: 1, tags: [{ label: '画幅', value: '16:9', kind: 'parameter' }, { label: '技能', value: '质量分析', kind: 'skill' }], images: [file] };
test('submission snapshots copy labels and durable image references without temporary URLs', () => {
    const result = submission.normalizeSubmission(input);
    input.tags[0].value = '1:1';
    assert.equal(result.tags[0].value, '16:9');
    assert.equal(result.images[0].previewUrl, file.url);
    assert.equal(result.images[0].downloadUrl, `${file.url}?download=true`);
    assert.deepEqual(submission.normalizeSubmission(JSON.stringify(result)), result);
    input.tags[0].value = '16:9';
});
test('unsafe, invalid and oversized historical metadata is discarded', () => {
    for (const raw of ['not-json', 'x'.repeat(32001), { version: 2 }]) assert.equal(submission.normalizeSubmission(raw), undefined);
    for (const url of ['data:image/png;base64,test', 'blob:test', 'javascript:alert(1)', 'https://example.com/a.png?sign=temporary', file.url.replace('a'.repeat(64), 'b'.repeat(64))]) {
        assert.equal(submission.normalizeSubmission({ ...input, images: [{ ...file, url }] }).images.length, 0);
    }
    assert.equal(submission.normalizeSubmission({ ...input, tags: [{ label: 'bad', value: 'bad', kind: 'script' }] }).tags.length, 0);
});
test('each historical turn retains its own selected parameters across persistence and later changes', () => {
    const first = history.createOperation({ moduleId: 'studio', pageId: 'studio', input: '第一版', title: '测试', submission: input }, 'operation-submission', 1);
    const second = history.appendOperation(first, { role: 'user', text: '第二版', submission: { ...input, tags: [{ label: '画幅', value: '1:1', kind: 'parameter' }] } }, 2, 'running');
    const restored = history.restoreOperations(JSON.parse(JSON.stringify([second])))[0];
    assert.equal(restored.events[0].data.display.tags[0].value, '16:9');
    assert.equal(restored.events[1].data.display.tags[0].value, '1:1');
    assert.equal(restored.events[0].data.attachments[0].url, file.url);
    assert.equal(first.events.length, 1);
});
test('legacy text-only history remains readable without invented parameter tags', () => {
    const first = history.createOperation({ moduleId: 'studio', pageId: 'studio', input: '旧记录', title: '测试' }, 'operation-legacy', 1);
    assert.equal(history.restoreOperations([first])[0].events[0].data, undefined);
});
test('pasted images enforce image count, supported raster MIME types and file size', () => {
    assert.equal(images.validatePastedImages([{ type: 'image/png', size: 123 }], 0), undefined);
    assert.match(images.validatePastedImages([{ type: 'image/png', size: 123 }], 4), /4/);
    assert.match(images.validatePastedImages([{ type: 'image/svg+xml', size: 123 }], 0), /PNG/);
    assert.match(images.validatePastedImages([{ type: 'image/png', size: 11 * 1024 * 1024 }], 0), /10 MB/);
    assert.match(images.validatePastedImages([{ type: 'image/png', size: 0 }], 0), /大于 0/);
});

test('structured data retains typed parameters, business identity and selected skill/tool IDs independently of labels', () => {
    const parameters = { ratio: '16:9', count: 2, deep_think: true, nested: { temperature: 0.7, stop: null }, modes: ['image'] };
    const data = submission.createMessageData({ businessId: 'studio:image', parameters,
        skills: [{ id: 'studio:image-edit', label: '图片编辑', moduleId: 'studio', parameters: { strength: 0.5 } }],
        tools: [{ id: 'media.image.generate', label: '图像生成', parameters: { retries: 1 } }], attachments: [file],
        tags: [{ label: '生成数量', value: '两张', kind: 'parameter' }] });
    parameters.nested.temperature = 1;
    const restored = submission.normalizeMessageData(JSON.stringify(data));
    assert.equal(restored.parameters.count, 2);
    assert.equal(restored.parameters.deep_think, true);
    assert.equal(restored.parameters.nested.temperature, 0.7);
    assert.equal(restored.parameters.nested.stop, null);
    assert.equal(restored.businessId, 'studio:image');
    assert.equal(restored.skills[0].id, 'studio:image-edit');
    assert.equal(restored.skills[0].parameters.strength, 0.5);
    assert.equal(restored.tools[0].id, 'media.image.generate');
    assert.equal(restored.display.tags[0].value, '两张');
    assert.equal(restored.attachments[0].url, file.url);
});
test('history stores one canonical data object and restores legacy display-only records without inventing parameters', () => {
    const data = submission.createMessageData({ businessId: 'agent', parameters: { deep_think: true }, skills: [{ id: 'mes:quality', label: '质量分析' }] });
    const one = history.createOperation({ moduleId: 'mes', pageId: 'mes', input: '分析质量', title: '测试', data }, 'operation-data', 1);
    const stored = JSON.parse(JSON.stringify(one));
    assert.equal(stored.events[0].submission, undefined);
    assert.equal(stored.events[0].data.parameters.deep_think, true);
    assert.deepEqual(history.restoreOperations([stored])[0].events[0].data, data);
    const legacy = { ...stored, events: [{ role: 'user', text: '旧消息', at: 1, submission: input }] };
    const restored = history.restoreOperations([legacy])[0].events[0];
    assert.deepEqual(restored.data.parameters, {});
    assert.equal(restored.data.display.tags[0].value, '16:9');
});
test('parameter JSON rejects lossy or non-serializable values before sending', () => {
    for (const parameters of [{ count: NaN }, { count: Infinity }, { value: undefined }, { date: new Date() }, { callback() {} }]) {
        assert.throws(() => submission.createMessageData({ businessId: 'test', parameters }), /JSON/);
    }
    const cycle = {}; cycle.self = cycle;
    assert.throws(() => submission.createMessageData({ businessId: 'test', parameters: cycle }), /JSON/);
});
test('messages can render parameter, skill and tool tags from data even without stored display labels', () => {
    const data = submission.createMessageData({ businessId: 'agent', parameters: { count: 2, enabled: false },
        skills: [{ id: 'mes:quality', label: '质量分析' }], tools: [{ id: 'query', label: '数据查询' }] });
    assert.deepEqual(submission.messageDataTags(data), [
        { label: 'count', value: '2', kind: 'parameter' }, { label: 'enabled', value: 'false', kind: 'parameter' },
        { label: '技能', value: '质量分析', kind: 'skill' }, { label: '工具', value: '数据查询', kind: 'tool' },
    ]);
});


test('stored object addresses survive submission history without temporary signatures', () => {
    const url = 'https://configured-storage.example/custom/path/file';
    const result = submission.normalizeSubmission({...input,images:[{...file,url}]});
    assert.equal(result.images[0].url,url);
    assert.equal(result.images[0].previewUrl,url);
    assert.equal(result.images[0].downloadUrl,url);
});

test('video preview tags accept only opaque artifact IDs and never restore arbitrary URLs', () => {
    const tag = { label: '原片', value: '演示视频', kind: 'parameter' };
    for (const videoArtifactId of ['123', 'd'.repeat(64), 'blob:local', 'https://example.com/v.mp4', '../video', '']) {
        const normalized = submission.normalizeSubmission({ version: 1, tags: [{ ...tag, videoArtifactId }] });
        assert.equal(normalized.tags[0].videoArtifactId, ['123', 'd'.repeat(64)].includes(videoArtifactId) ? videoArtifactId : undefined);
    }
});
