import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
const root = fileURLToPath(new URL('../', import.meta.url));
await mkdir(path.join(root, 'node_modules/.tmp'), { recursive: true });
const dir = await mkdtemp(path.join(root, 'node_modules/.tmp/studio-image-'));
for (const [name, sourcePath] of Object.entries({
    'image-generation': 'modules/studio/src/image-generation.ts',
    model: 'modules/studio/src/model.ts',
    conversation: 'modules/studio/src/conversation.ts',
    'application-chat': 'packages/client/src/application-chat.ts',
    'chat-response': 'packages/client/src/chat-response.ts',
    artifacts: 'packages/client/src/artifacts.ts',
})) {
    let source = await readFile(path.join(root, sourcePath), 'utf8');
    source = source.replace("'@agentstart/client/application-chat'", "'./application-chat'").replace("'@agentstart/client/artifacts'", "'./artifacts'");
    const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace(/from '(\.\/[^']+)'/g, "from '$1.mjs'");
    await writeFile(path.join(dir, `${name}.mjs`), output);
}
await writeFile(path.join(dir, 'host-session-storage.mjs'), 'export const getHostAuthHeaders = () => ({ Authorization: "Bearer test-session" });');
await writeFile(path.join(dir, 'ConversationResult.mjs'), 'export const Result = () => null;');
await writeFile(path.join(dir, 'submission.mjs'), 'export const describeStudio = () => [];');
await writeFile(path.join(dir, 'CreationToolbar.mjs'), 'export const ConversationToolbar = () => null;');
await writeFile(path.join(dir, 'references.mjs'), 'export const visualStyles = ["商业摄影", "胶片质感", "冷调产品"]; export const studioReferences = [{id:"citrus"}];');
const { parseGeneratedImages, buildImageQuery } = await import(pathToFileURL(path.join(dir, 'image-generation.mjs')));
const { buildStudioSnapshot, buildStudioQuery, buildStudioSearch, studioCreationDefaults } = await import(pathToFileURL(path.join(dir, 'model.mjs')));
const { default: runtime } = await import(pathToFileURL(path.join(dir, 'conversation.mjs')));
const originalFetch = globalThis.fetch;
after(async () => { globalThis.fetch = originalFetch; await rm(dir, { recursive: true, force: true }); });
const url = 'https://images.example.com/generated.png?Expires=1797339264&OSSAccessKeyId=test&Signature=7F8GAX8Ce8%2FYMO%2F4r95jHj1LYqc%3D';
const managedUrl = '/agent-start/artifacts/' + 'c'.repeat(64) + '/content';
const managedImage = {artifactId:'c'.repeat(64),url:managedUrl,filename:'image.png',kind:'image',mimeType:'image/png',status:'READY',byteSize:1234,previewUrl:managedUrl,downloadUrl:managedUrl+'?download=true',size:'2048x2048'};
const managedResponse = {outputs:{images:[managedImage],imageUrl:managedUrl}};
const legacy = `{success=true, data={imageUrl=${url}, usage={height=2048, image_count=1, width=2048}, images=[{url=${url}, size=2048x2048}]}, content=[], metadata={}, provider=plugin, connectorId=media.image, actionId=generate, connectionId=}`;
test('parses the supplied legacy answer through direct, JSON-string, and OpenAI envelopes without damaging signatures', () => {
    for (const response of [{ answer: legacy }, { choices: [{ message: { content: JSON.stringify({ answer: legacy }) } }] }, { data: { outputs: { answer: legacy } } }]) {
        assert.deepEqual(parseGeneratedImages(response), [{ url, size: '2048x2048' }]);
    }
});
test('keeps real structured image lists and resolution while deduplicating imageUrl', () => {
    assert.deepEqual(parseGeneratedImages({ answer: { success: true, data: { imageUrl: url, images: [{ url, size: '2048x2048' }, { url: 'https://images.example.com/second.png' }] } } }), [
        { url, size: '2048x2048' }, { url: 'https://images.example.com/second.png' },
    ]);
});
test('does not report success for failed, malformed, missing or unsafe results', () => {
    for (const response of [{ answer: '{success=false, data={imageUrl=https://images.example.com/stale.png}}' }, { success: false, data: { imageUrl: url } }, { choices: [{ message: { content: '暂无图片' } }] }, { imageUrl: 'javascript:alert(1)' }, { data: { imageUrl: 'data:image/png;base64,aaa' } }]) assert.throws(() => parseGeneratedImages(response), /失败|未找到/);
});
test('submits settings to text2image and returns real media in the persisted conversation block', async () => {
    const requests = [];
    globalThis.fetch = async (endpoint, options) => { requests.push({ endpoint, ...options, body: JSON.parse(options.body) }); return Response.json(managedResponse); };
    const request = { pageId: 'studio', initial: true, input: '夏日气泡水广告', snapshot: { ratio: '16:9', style: '胶片质感' }, signal: new AbortController().signal };
    const result = await runtime.execute(request);
    const call = requests[0];
    assert.equal(call.endpoint, '/chatapi/agent-start/internal/apps/by-code/text2image/chat/completions');
    assert.equal(call.headers.Authorization, 'Bearer test-session');
    assert.equal(call.body.stream, false);
    assert.equal(call.body.data.query, buildImageQuery(request.input, '16:9', '胶片质感'));
    assert.equal(call.body.messages[0].content, call.body.data.query);
    assert.deepEqual(result.data.images, [managedImage]);
    assert.equal(result.data.imageUrl, managedUrl);
    assert.equal(result.data.generated, true);
    assert.equal(result.snapshot.prompt, request.input);
    const next = await runtime.execute({ ...request, initial: false, input: '背景改为海边', snapshot: { ...result.snapshot, ratio: '3:4' } });
    assert.match(requests[1].body.data.query, /夏日气泡水广告\n修改要求：背景改为海边/);
    assert.match(requests[1].body.data.query, /画面比例：3:4/);
    assert.equal(next.data.imageUrl, managedUrl);
});
test('preserves gateway errors and cancellation rather than returning a sample', async () => {
    globalThis.fetch = async () => Response.json({ message: '应用尚未发布' }, { status: 403 });
    const request = { pageId: 'studio', initial: true, input: '测试画面', snapshot: {}, signal: new AbortController().signal };
    await assert.rejects(runtime.execute(request), /应用尚未发布/);
    const controller = new AbortController();
    globalThis.fetch = async (_, options) => new Promise((_, reject) => options.signal.addEventListener('abort', () => reject(options.signal.reason), { once: true }));
    const pending = runtime.execute({ ...request, signal: controller.signal });
    controller.abort(new DOMException('用户已取消', 'AbortError'));
    await assert.rejects(pending, { name: 'AbortError' });
});

test('new task and full editor produce identical image query and request parameters', async () => {
    const calls = [];
    globalThis.fetch = async (_, options) => { calls.push(JSON.parse(options.body)); return Response.json(managedResponse); };
    const input = '  夏日产品广告  ';
    const values = { ratio: '3:4', style: '冷调产品' };
    const taskSnapshot = buildStudioSnapshot('studio', input, values);
    const search = buildStudioSearch('studio', input, values);
    const editorSnapshot = buildStudioSnapshot('studio', search.prompt, search);
    assert.deepEqual(taskSnapshot, editorSnapshot);
    for (const snapshot of [taskSnapshot, editorSnapshot]) await runtime.execute({ pageId: 'studio', input, snapshot, initial: true, signal: new AbortController().signal });
    assert.deepEqual(calls[0], calls[1]);
    assert.match(calls[0].data.query, /画面比例：3:4/);
    assert.match(calls[0].data.query, /视觉方向：冷调产品/);
    assert.equal(studioCreationDefaults('studio').ratio, buildStudioSnapshot('studio', input).ratio);
});
test('video task strings, editor numbers, and editor links retain the same duration and query', () => {
    const input = '产品镜头缓慢推进';
    const task = buildStudioSnapshot('studio-video', input, { ratio: '9:16', style: '胶片质感', duration: '10' });
    const editor = buildStudioSnapshot('studio-video', input, { ratio: '9:16', style: '胶片质感', duration: 10 });
    const linked = buildStudioSnapshot('studio-video', input, buildStudioSearch('studio-video', input, task));
    assert.deepEqual(task, editor);
    assert.deepEqual(task, linked);
    assert.equal(task.duration, 10);
    assert.equal(buildStudioQuery(task), buildStudioQuery(editor));
    assert.match(buildStudioQuery(task), /片段时长：10 秒/);
    assert.equal(buildStudioSnapshot('studio-video', input, { duration: 'invalid', ratio: 'invalid', style: 'invalid' }).duration, 5);
});

test('keeps successive image revisions in the same artifact conversation', async () => {
    const calls = [];
    globalThis.fetch = async (_, options) => { calls.push(JSON.parse(options.body)); return Response.json(managedResponse); };
    for (const initial of [true, false]) await runtime.execute({ pageId: 'studio', input: '产品摄影', snapshot: {}, initial, conversationId: 'operation-same-session', signal: new AbortController().signal });
    assert.deepEqual(calls.map(call => call.conversation_id), ['operation-same-session', 'operation-same-session']);
});

test('managed images preserve durable file metadata without storing expiring media URLs', () => {
    const artifactId = 'a'.repeat(64); const url = `/agent-start/artifacts/${artifactId}/content`;
    const file = {artifactId, url, filename:'result.png', previewUrl:url, downloadUrl:url+'?download=true', byteSize:1200, size:'1024x1024'};
    const parsed = parseGeneratedImages({outputs:{images:[file],imageUrl:url}});
    assert.equal(parsed.length,1); assert.equal(parsed[0].artifactId,artifactId); assert.equal(parsed[0].url,url); assert.equal(parsed[0].downloadUrl,file.downloadUrl);
    assert.equal(parseGeneratedImages(`{images=[{url=${url}, size=1024x1024}], imageUrl=${url}}`)[0].url,url);
});

test('new generation cannot publish a vendor URL as a stored conversation result', async () => {
 globalThis.fetch = async () => Response.json({answer:legacy});
 await assert.rejects(runtime.execute({pageId:'studio',input:'test',snapshot:{},initial:true,signal:new AbortController().signal}), /尚未完成成果存储/);
});

test('restores managed artifact metadata from an older Java Map answer', () => {
    const answer = `{success=true, data={imageUrl=${managedUrl}, images=[{artifactId=${managedImage.artifactId}, filename=image.png, kind=image, mimeType=image/png, byteSize=1234, status=READY, url=${managedUrl}, previewUrl=${managedUrl}, downloadUrl=${managedUrl}?download=true, size=2048x2048}]}}`;
    assert.deepEqual(parseGeneratedImages({answer}), [{...managedImage}]);
});
test('resolves artifact previews against the gateway origin without duplicating proxy paths', async () => {
    const { artifactBrowserUrl } = await import(pathToFileURL(path.join(dir, 'artifacts.mjs')));
    assert.equal(artifactBrowserUrl(managedUrl, 'https://agent.example.com'), 'https://agent.example.com/chatapi'+managedUrl);
    assert.equal(artifactBrowserUrl('/chatapi'+managedUrl, 'https://agent.example.com'), 'https://agent.example.com/chatapi'+managedUrl);
});

test('application requests carry the same structured message data as the saved user turn', async () => {
    const calls = [];
    globalThis.fetch = async (_, options) => { calls.push(JSON.parse(options.body)); return Response.json(managedResponse); };
    const data = { version: 1, businessId: 'studio-image', parameters: { ratio: '16:9', count: 2 },
        skills: [{ id: 'studio:image', label: '图片生成' }], tools: [], attachments: [] };
    await runtime.execute({ pageId: 'studio', initial: true, input: '产品图片', snapshot: { ratio: '16:9' }, data, signal: new AbortController().signal });
    assert.deepEqual(calls[0].data.parameters, data.parameters);
    assert.deepEqual(calls[0].data.skills, data.skills);
    assert.deepEqual(calls[0].data.tools, []);
    assert.deepEqual(calls[0].data.attachments, []);
    assert.equal(calls[0].data.businessId, 'studio-image');
    assert.equal(typeof calls[0].data, 'object');
    assert.equal(calls[0].data._chat_submission, undefined);
});

test('Markdown media recognizes old same-origin absolute artifact links and rejects remote lookalikes', async () => {
    const { artifactReferenceId } = await import(pathToFileURL(path.join(dir, 'artifacts.mjs')));
    const origin = 'http://localhost:5178';
    assert.equal(artifactReferenceId(managedUrl, origin), managedImage.artifactId);
    assert.equal(artifactReferenceId(origin + managedUrl, origin), managedImage.artifactId);
    assert.equal(artifactReferenceId(origin + '/chatapi' + managedUrl + '?download=true', origin), managedImage.artifactId);
    assert.equal(artifactReferenceId('https://remote.example' + managedUrl, origin), undefined);
    assert.equal(artifactReferenceId('javascript:alert(1)', origin), undefined);
});
