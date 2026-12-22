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
    'video-generation': 'modules/studio/src/video-generation.ts',
    'reference-upload': 'modules/studio/src/reference-upload.ts',
    model: 'modules/studio/src/model.ts',
    submission: 'modules/studio/src/submission.ts',
    conversation: 'modules/studio/src/conversation.ts',
    'application-chat': 'packages/client/src/application-chat.ts',
    'application-stream': 'packages/client/src/application-stream.ts',
    'task-cards': 'packages/sdk/src/task-cards.ts',
    'chat-response': 'packages/client/src/chat-response.ts',
    artifacts: 'packages/client/src/artifacts.ts',
    'artifact-contract': 'packages/sdk/src/artifacts.ts',
})) {
    let source = await readFile(path.join(root, sourcePath), 'utf8');
    if (name === 'task-cards') source = source.replace("'./artifacts'", "'./artifact-contract'");
    source = source.replaceAll("'@agentstart/sdk/artifacts'", "'./artifact-contract'").replace("'@agentstart/client/application-chat'", "'./application-chat'").replace("'@agentstart/client/artifacts'", "'./artifacts'").replace("'@agentstart/sdk/task-cards'", "'./task-cards'");
    const output = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace(/from '(\.\/[^']+)'/g, "from '$1.mjs'");
    await writeFile(path.join(dir, `${name}.mjs`), output);
}
await writeFile(path.join(dir, 'host-session-storage.mjs'), 'export const getHostAuthHeaders = () => ({ Authorization: "Bearer test-session" });');
await writeFile(path.join(dir, 'ConversationResult.mjs'), 'export const Result = () => null;');
await writeFile(path.join(dir, 'CreationToolbar.mjs'), 'export const ConversationToolbar = () => null;');
await writeFile(path.join(dir, 'references.mjs'), 'export const visualStyles = ["商业摄影", "胶片质感", "冷调产品"]; export const studioReferences = [{id:"citrus"}];');
const { parseGeneratedImages, buildImageQuery } = await import(pathToFileURL(path.join(dir, 'image-generation.mjs')));
const { buildStudioSnapshot, buildStudioQuery, buildStudioSearch, studioCreationDefaults, studioTaskType } = await import(pathToFileURL(path.join(dir, 'model.mjs')));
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
test('submits only the image description to text2image and returns real media in the persisted conversation block', async () => {
    const requests = [];
    globalThis.fetch = async (endpoint, options) => { requests.push({ endpoint, ...options, body: JSON.parse(options.body) }); return Response.json(managedResponse); };
    const request = { pageId: 'studio', initial: true, input: '夏日气泡水广告', snapshot: { ratio: '16:9', style: '胶片质感' }, signal: new AbortController().signal };
    const result = await runtime.execute(request);
    const call = requests[0];
    assert.equal(call.endpoint, '/chatapi/agent-start/internal/apps/by-code/text2image/chat/completions');
    assert.equal(call.headers.Authorization, 'Bearer test-session');
    assert.equal(call.body.stream, true);
    assert.equal(call.body.data.query, request.input);
    assert.equal(call.body.messages[0].content, call.body.data.query);
    assert.deepEqual(result.data.files, [{artifactId: managedImage.artifactId, kind: managedImage.kind, url: managedImage.url}]);
    assert.equal(result.data.files[0].url, managedUrl);
    assert.equal(result.data.generated, true);
    assert.equal(result.snapshot.prompt, request.input);
    const next = await runtime.execute({ ...request, initial: false, input: '背景改为海边', snapshot: { ...result.snapshot, ratio: '3:4' } });
    assert.match(requests[1].body.data.query, /夏日气泡水广告\n修改要求：背景改为海边/);
    assert.doesNotMatch(requests[1].body.data.query, /画面比例|视觉方向/);
    assert.equal(next.data.files[0].url, managedUrl);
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
    assert.equal(calls[0].data.query, input.trim());
    assert.doesNotMatch(calls[0].data.query, /画面比例|视觉方向/);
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


test('keeps absolute HTTP and HTTPS media URLs and signed query strings unchanged', async () => {
    const { artifactBrowserUrl } = await import(pathToFileURL(path.join(dir, 'artifacts.mjs')));
    for (const complete of [
        'https://as-cos.igoodidea.com/artifacts/image?q-signature=a%2Fb%3D&name=a+b.png',
        'http://as-cos.igoodidea.com/artifacts/video?q-signature=a%2Fb%3D&name=a+b.mp4',
        'HTTPS://AS-COS.IGOODIDEA.COM/artifacts/image?value=a%2fb',
    ]) {
        assert.equal(artifactBrowserUrl(complete, 'https://agent.example.com'), complete);
        assert.equal(artifactBrowserUrl(complete), complete);
    }
    assert.equal(artifactBrowserUrl('//as-cos.igoodidea.com/video', 'https://agent.example.com'), 'https://as-cos.igoodidea.com/video');
});

test('preview and download responses use the COS domain without a gateway prefix', async () => {
    const { artifactUrl } = await import(pathToFileURL(path.join(dir, 'artifacts.mjs')));
    for (const [name, download] of [['image.png', false], ['video.mp4', true]]) {
        const complete = `https://as-cos.igoodidea.com/artifacts/${name}?q-signature=a%2Fb%3D&name=a+b`;
        globalThis.fetch = async endpoint => {
            assert.equal(endpoint, `/chatapi/agent-start/artifacts/${managedImage.artifactId}/url?download=${download}`);
            return Response.json({code:'ok',data:{url:complete}});
        };
        assert.deepEqual(await artifactUrl(managedImage.artifactId, download), {url:complete});
    }
});


test('text-to-video calls the existing application and publishes only archived video references', async () => {
    const video = { ...managedImage, filename: 'clip.mp4', kind: 'video', mimeType: 'video/mp4' };
    delete video.size;
    let call;
    globalThis.fetch = async (endpoint, options) => {
        call = {endpoint, body: JSON.parse(options.body)};
        return Response.json({ choices: [{message: {content: JSON.stringify({outputs: {video, videoUrl: video.url}})}}] });
    };
    const result = await runtime.execute({ pageId: 'studio-video', initial: true, input: '产品镜头推进',
        snapshot: {ratio: '16:9', duration: 10, style: '商业摄影'}, signal: new AbortController().signal });
    assert.equal(call.endpoint, '/chatapi/agent-start/internal/apps/by-code/text2video/chat/completions');
    assert.equal(call.body.stream, true);
    assert.match(call.body.data.query, /10/);
    assert.equal(result.data.generated, true);
    assert.deepEqual(result.data.files, [{artifactId: video.artifactId, kind: video.kind, url: video.url}]);
    assert.equal(result.data.files[0].url, video.url);
    assert.equal(result.data.files[0].artifactId, video.artifactId);
});

test('text-to-video rejects temporary vendor URLs and keeps application errors', async () => {
    const request = {pageId:'studio-video',initial:true,input:'产品镜头',snapshot:{},signal:new AbortController().signal};
    globalThis.fetch = async () => Response.json({outputs:{videoUrl:'https://vendor.example/temporary.mp4'}});
    await assert.rejects(runtime.execute(request), /尚未完成成果存储/);
    globalThis.fetch = async () => Response.json({message:'视频应用尚未发布'}, {status:403});
    await assert.rejects(runtime.execute(request), /视频应用尚未发布/);
});


test('image and video plugin responses keep full object addresses after archival', async () => {
    for (const [pageId, kind, mimeType] of [['studio','image','image/png'],['studio-video','video','video/mp4']]) {
        const objectUrl = 'https://configured-storage.example/custom/path/file';
        const file = {...managedImage, kind, mimeType, url:objectUrl, previewUrl:objectUrl, downloadUrl:objectUrl};
        delete file.size;
        globalThis.fetch = async () => Response.json({outputs: kind === 'image' ? {images:[file],imageUrl:objectUrl} : {video:file,videoUrl:objectUrl}});
        const result = await runtime.execute({pageId,initial:true,input:'生成内容',snapshot:{},signal:new AbortController().signal});
        assert.equal(result.data.files[0].url, objectUrl);
        assert.deepEqual(Object.keys(result.data.files[0]), ['artifactId','kind','url']);
    }
});

test('owned object URL lookup is vendor-neutral and full HTTP links never get prefixed', async () => {
    const {resolveArtifactId} = await import(pathToFileURL(path.join(dir, 'artifacts.mjs')));
    const full = 'https://configured-storage.example/custom/path/file';
    globalThis.fetch = async endpoint => {
        assert.equal(endpoint, '/chatapi/agent-start/artifacts/resolve?url=' + encodeURIComponent(full));
        return Response.json({code:'ok',data:{artifactId:managedImage.artifactId}});
    };
    assert.equal(await resolveArtifactId(full), managedImage.artifactId);
});

test('compact public-image results normalize without repeating URL fields on the wire', () => {
 const file = {artifactId:'d'.repeat(64),kind:'image',url:'https://as-cos.igoodidea.com/artifacts/text2image/2026-12-10/example.png'};
 const result = parseGeneratedImages({text:'已生成 1 张图片。',files:[file]});
 assert.equal(result.length,1);assert.equal(result[0].url,file.url);assert.equal(result[0].status,'READY');
 assert.equal(result[0].downloadUrl,file.url);
});

test('snowflake artifact IDs remain exact strings through compact parsing and URL resolution', async () => {
 const id='2131031895779950594';
 const file={artifactId:id,kind:'image',url:'https://as-cos.igoodidea.com/artifacts/text2image/2026-12-10/image.png'};
 const parsed=parseGeneratedImages({text:'已生成 1 张图片。',files:[file]});
 assert.equal(parsed[0].artifactId,id);assert.equal(typeof parsed[0].artifactId,'string');
 const {artifactReferenceId,artifactMessageMarkdown}=await import(pathToFileURL(path.join(dir,'artifacts.mjs')));
 assert.equal(artifactReferenceId('/agent-start/artifacts/'+id+'/content'),id);
 assert.match(artifactMessageMarkdown(JSON.stringify({text:'图片',files:[file]})),/!\[生成的图片\]/);
});


test('image applications allow the configured ten-minute generation plus workflow overhead', async () => {
    const {invokeApplication} = await import(pathToFileURL(path.join(dir, 'application-chat.mjs')));
    for (const [appCode, timeout] of [['text2image',900000],['text2video',3900000]]) {
        globalThis.fetch = async (_url, request) => {
            assert.equal(JSON.parse(request.body).timeout_ms, timeout);
            return Response.json({ok:true});
        };
        await invokeApplication({appCode,query:'test',signal:new AbortController().signal});
    }
});


test('image conversation omits snapshot parameters and only full editor requests apply settings once', async () => {
    assert.deepEqual(runtime.describe({mode:'image',ratio:'16:9',style:'商业摄影'}), []);
    assert.deepEqual(runtime.describe({}), []);
    assert.deepEqual(runtime.buildData({mode:'image',ratio:'16:9',style:'商业摄影',prompt:'旧描述'}), {parameters:{}});
    assert.equal(runtime.buildData({mode:'video',duration:10}).parameters.duration, 10);
    const calls = [];
    globalThis.fetch = async (_, options) => { calls.push(JSON.parse(options.body)); return Response.json(managedResponse); };
    const snapshot = buildStudioSnapshot('studio', '产品广告', {ratio:'3:4',style:'冷调产品',imageSettingsExplicit:true});
    const result = await runtime.execute({pageId:'studio',initial:true,input:'产品广告',snapshot,signal:new AbortController().signal});
    assert.match(calls[0].data.query, /画面比例：3:4/);
    await runtime.execute({pageId:'studio',initial:false,input:'增加阳光',snapshot:result.snapshot,signal:new AbortController().signal});
    assert.doesNotMatch(calls[1].data.query, /画面比例|视觉方向/);
    assert.match(calls[1].data.query, /增加阳光/);
});

test('image-to-video transmits archived first-frame references and retains them across revisions', async () => {
    const video = {artifactId:'789',kind:'video',url:'https://store.example/video.mp4'};
    const calls=[];
    globalThis.fetch=async (url,options)=>{calls.push({url,body:JSON.parse(options.body)});return Response.json({answer:JSON.stringify({files:[video]})});};
    const snapshot=buildStudioSnapshot('studio-image-video','让产品动起来',{attachments:[managedImage],duration:10});
    const first=await runtime.execute({pageId:'studio-image-video',input:'让产品动起来',snapshot,initial:true,conversationId:'video-multi',signal:new AbortController().signal});
    const second=await runtime.execute({pageId:'studio-image-video',input:'镜头改成缓慢环绕',snapshot:first.snapshot,initial:false,conversationId:'video-multi',signal:new AbortController().signal});
    assert.equal(second.data.generated,true);
    assert.equal(calls.length,2);
    assert.equal(calls[0].body.data.parameters.generationMode,'IMAGE_TO_VIDEO');
    assert.equal(calls[1].body.data.attachments[0].artifactId,managedImage.artifactId);
    assert.equal(calls[1].body.conversation_id,'video-multi');
    assert.equal(calls[1].body.data.query,'镜头改成缓慢环绕');
    assert.equal(calls[0].body.stream,true);
    assert.ok(calls[0].body.timeout_ms>3600000);
});

test('reusing an image-to-video preview resolves its original frame once with an empty attachment tray', async () => {
    const calls = [];
    globalThis.fetch = async (url, options) => {
        calls.push(url);
        if (url.endsWith('/file')) return Response.json({ code: 'ok', data: managedImage });
        assert.equal(JSON.parse(options.body).data.attachments[0].artifactId, managedImage.artifactId);
        return Response.json({ outputs: { files: [{ artifactId: '789', kind: 'video', url: '/agent-start/artifacts/789/content' }] } });
    };
    const request = {
        pageId: 'studio-image-video', input: '镜头拉远', initial: false, signal: new AbortController().signal,
        snapshot: { mode: 'image-video', firstFrameId: managedImage.artifactId, prompt: '沿河岸推进', attachments: [] },
        data: { version: 1, businessId: 'studio:creation', parameters: {}, skills: [], tools: [], attachments: [] },
    };
    const result = await runtime.execute(request);
    assert.deepEqual(calls, [
        '/chatapi/agent-start/artifacts/' + managedImage.artifactId + '/file',
        '/chatapi/agent-start/internal/apps/by-code/text2video/chat/completions',
    ]);
    assert.equal(result.snapshot.firstFrameId, managedImage.artifactId);
    assert.equal(result.data.attachments[0].artifactId, managedImage.artifactId);
    await assert.rejects(runtime.execute({ ...request, snapshot: { firstFrameId: '123' } }), /首帧不匹配/);
    assert.equal(calls.length, 3);
});

test('missing first frame is refused before an application request, while clarification is a text turn', async()=>{
    let calls=0;
    globalThis.fetch=async()=>{calls++;return Response.json({answer:'请先上传要用作首帧的图片。'});};
    await assert.rejects(runtime.execute({pageId:'studio-image-video',input:'让它动起来',snapshot:{},initial:true,signal:new AbortController().signal}),/首帧图片/);
    assert.equal(calls,0);
    const reply=await runtime.execute({pageId:'studio-video',input:'怎么使用图生视频？',snapshot:{},initial:false,signal:new AbortController().signal});
    assert.equal(reply.data.replyOnly,true);
    assert.match(reply.text,/首帧/);
});

test('video stream reads real progress and completion across arbitrarily split UTF-8 frames', async()=>{
    const {readApplicationStream}=await import(pathToFileURL(path.join(dir,'application-stream.mjs')));
    const artifact={artifactId:'987',kind:'video',url:'https://store.example/video.mp4'};
    const frames=[['workflow_started',{conversation_id:'same'}],['node_progress',{status:'QUEUED',run_id:'r'}],['node_progress',{status:'STORING'}],['message',{choices:[{delta:{content:JSON.stringify({files:[artifact]})}}]}],['workflow_finished',{status:'succeeded',outputs:{},run_id:'r'}]];
    const bytes=new TextEncoder().encode(frames.map(([event,data])=>`event: ${event}\r\ndata: ${JSON.stringify(data)}\r\n\r\n`).join(''));
    const progress=[];
    const response=new Response(new ReadableStream({start(controller){for(let i=0;i<bytes.length;i+=7)controller.enqueue(bytes.slice(i,i+7));controller.close();}}));
    const result=await readApplicationStream(response,message=>progress.push(message));
    assert.equal(result.conversation_id,'same');assert.equal(result.run_id,'r');
    assert.match(result.answer,/987/);assert.ok(progress.includes('视频任务排队中'));assert.ok(progress.includes('视频已生成，正在存储成果'));
});

test('video disconnection and terminal errors do not return a sample or resubmit generation', async()=>{
    const {readApplicationStream}=await import(pathToFileURL(path.join(dir,'application-stream.mjs')));
    await assert.rejects(readApplicationStream(new Response('event: node_progress\ndata: {"status":"RUNNING"}\n\n')),/后台任务可能仍在运行/);
    await assert.rejects(readApplicationStream(new Response('event: error\ndata: {"message":"模型参数无效"}\n\n')),/模型参数无效/);
    await assert.rejects(readApplicationStream(new Response('event: workflow_finished\ndata: {"status":"failed","error":"生成失败"}\n\n')),/生成失败/);
});

test('studio forwards task events while persisting only final workflow files, including after intermediate media nodes', async () => {
    for (const [pageId, kind] of [['studio', 'image'], ['studio-video', 'video'], ['studio-image-video', 'video']]) {
        const final = { artifactId: '2131031895779950594', kind, url: 'https://store.example/final' };
        const intermediate = { artifactId: '123', kind, url: 'https://store.example/working' };
        const frames = [
            ['task_card', { cardId: 'node', type: kind, seq: 0, status: 'RUNNING' }],
            ['task_status', { cardId: 'node', seq: 1, status: 'SUCCEEDED', result: { files: [intermediate] } }],
            ['message', { choices: [{ delta: { content: JSON.stringify({ files: [final] }) } }] }],
            ['workflow_finished', { status: 'succeeded', outputs: { answer: { files: [final] } } }],
        ];
        globalThis.fetch = async () => new Response(
            frames.map(([name, payload]) => `event: ${name}\ndata: ${JSON.stringify(payload)}\n\n`).join(''),
            { headers: { 'Content-Type': 'text/event-stream' } },
        );
        const events = [], previews = [];
        const result = await runtime.execute({
            pageId, initial: true, input: '产品摄影', snapshot: { files: [intermediate], attachments: [managedImage],
                ratio: '9:16', style: '胶片质感', duration: 10 }, signal: new AbortController().signal,
            onTaskEvent: (event, preview) => { events.push(event); previews.push(preview); },
        });
        const preview = previews[0];
        assert.equal(preview.pageId, pageId);
        assert.equal(preview.mode, pageId === 'studio-image-video' ? 'image-video' : kind);
        assert.equal(studioTaskType(preview.mode), kind);
        assert.equal(preview.prompt, '产品摄影');
        assert.equal(preview.ratio, '9:16');
        assert.equal(preview.style, '胶片质感');
        assert.equal(preview.duration, kind === 'video' ? 10 : undefined);
        assert.equal(preview.firstFrameId, pageId === 'studio-image-video' ? managedImage.artifactId : undefined);
        assert.equal(preview.files, undefined);
        assert.equal(preview.attachments, undefined);
        assert.doesNotMatch(JSON.stringify(preview), /https?:|\/content|videoUrl/);
        assert.equal(previews[1], undefined);
        assert.deepEqual(events.map(item => item.event), ['task_card', 'task_status']);
        assert.deepEqual(events[1].result.files, [intermediate]);
        assert.deepEqual(result.data.files, [final]);
    }
});

test('only video tasks receive the current revision in a mixed video workflow', async () => {
    for (const mode of ['remix', 'storyboard', undefined]) assert.equal(studioTaskType(mode), undefined);
    const frames = [
        ['task_card', {cardId:'still', type:'image', seq:0, status:'RUNNING'}],
        ['task_card', {cardId:'clip', type:'video', seq:0, status:'RUNNING'}],
        ['task_status', {cardId:'clip', seq:1, status:'RUNNING', stage:'正在保存视频'}],
        ['workflow_finished', {status:'succeeded', outputs:{files:[{artifactId:'123',kind:'video',url:'/agent-start/artifacts/123/content'}]}}],
    ];
    globalThis.fetch = async () => new Response(frames.map(([name, payload]) =>
        'event: ' + name + '\ndata: ' + JSON.stringify(payload) + '\n\n').join(''), {headers:{'Content-Type':'text/event-stream'}});
    const events = [];
    await runtime.execute({pageId:'studio-video', initial:false, input:'拉远镜头', signal:new AbortController().signal,
        snapshot:{prompt:'花园', videoUrl:'/previous.mp4',generated:true}, onTaskEvent:(event, preview)=>events.push({event,preview})});
    assert.equal(events.length, 3);
    assert.equal(events[0].preview, undefined);
    assert.equal(events[1].preview.prompt, '花园\n修改要求：拉远镜头');
    assert.equal(events[1].preview.videoUrl, undefined);
    assert.equal(events[2].preview, undefined);
});

test('first-frame upload archives file bytes before returning a durable reference', async()=>{
    const {uploadReferenceImage}=await import(pathToFileURL(path.join(dir,'reference-upload.mjs')));
    const previous=globalThis.FileReader;
    globalThis.FileReader=class {readAsDataURL(){this.result='data:image/png;base64,aW1hZ2U=';this.onload();}};
    const calls=[];
    globalThis.fetch=async(url,options)=>{
        calls.push({url,options});
        if(options?.method==='POST')return Response.json({code:'ok',data:{id:managedImage.artifactId}});
        if(url.endsWith('/file'))return Response.json({code:'ok',data:managedImage});
        return Response.json({code:'ok',data:{status:'READY'}});
    };
    try{
        const file=await uploadReferenceImage(new File(['image'],'frame.png',{type:'image/png'}));
        assert.equal(file.artifactId,managedImage.artifactId);
        assert.match(JSON.parse(calls[0].options.body).url,/^data:image\/png;base64,/);
        assert.equal(calls.length,3);
        await assert.rejects(uploadReferenceImage(new File(['gif'],'frame.gif',{type:'image/gif'})),/JPG/);
    }finally{globalThis.FileReader=previous;}
});

test('the editor sends every ordered reference to image generation and never silently drops extra video frames', async () => {
    const calls = [];
    globalThis.fetch = async (_, options) => { calls.push(JSON.parse(options.body)); return Response.json(managedResponse); };
    const attachments = ['71', '72', '73'].map(artifactId => ({
        ...managedImage, artifactId, url: '/agent-start/artifacts/' + artifactId + '/content',
    }));
    const request = { initial: true, input: '保留商品包装', signal: new AbortController().signal };
    const snapshot = buildStudioSnapshot('studio-product', request.input, {
        imageSettingsExplicit: true, attachments, referenceRoles: ['主体', '场景', '构图'],
    });
    const result = await runtime.execute({ ...request, pageId: 'studio-product', snapshot });
    assert.match(calls[0].data.query, /图1参考主体，图2参考场景，图3参考构图/);
    assert.deepEqual(calls[0].data.attachments.map(file => file.artifactId), ['71', '72', '73']);
    assert.deepEqual(result.snapshot.referenceRoles, ['主体', '场景', '构图']);
    for (const pageId of ['studio-video', 'studio-image-video']) {
        await assert.rejects(runtime.execute({ ...request, pageId, snapshot: { attachments } }), /合成首帧/);
    }
    assert.equal(calls.length, 1);
});

test('configured studio keeps 8 seconds, model keys and typed choices through generation and follow-up', async () => {
    const calls = [];
    globalThis.fetch = async (url, options) => {
        calls.push({url, ...JSON.parse(options.body)});
        return Response.json({answer: '请补充场景。'});
    };
    const data = { version: 1, businessId: 'studio-video', entry: 'text-to-video', configRevision: 'rev-1',
        parameters: { duration: 8, videoModel: 'quality', mark: false, level: 0 }, skills: [], tools: [], attachments: [] };
    const request = { pageId: 'studio-video', initial: true, input: '海浪', data, signal: new AbortController().signal,
        snapshot: { duration: 5, style: '商业摄影', sampleId: 'local', files: ['private'], query: 'old' } };
    const first = await runtime.execute(request);
    assert.equal(first.snapshot.duration,8);
    assert.deepEqual(first.snapshot.invocation, data.parameters);
    assert.equal(calls[0].model, 'spring-agent');
    assert.equal(calls[0].data.configRevision, 'rev-1');
    assert.equal(calls[0].data.entry, 'text-to-video');
    assert.deepEqual(calls[0].data.parameters, { ...data.parameters, pageId: 'studio-video', prompt: '海浪', mode: 'video', generationMode: 'TEXT_TO_VIDEO' });
    assert.match(calls[0].data.query, /8 秒/);
    assert.doesNotMatch(calls[0].data.query, /商业摄影|画面比例/);
    await runtime.execute({ ...request, snapshot: first.snapshot, input: '更亮', initial: false,
        data: { ...data, businessId: 'studio:creation', parameters: { duration: 10, videoModel: 'standard' } } });
    assert.equal(calls[1].data.parameters.duration, 10);
    assert.equal(calls[1].data.parameters.videoModel, 'standard');
    assert.equal(calls[1].data.query, '更亮');
    assert.equal(first.snapshot.invocation.duration, 8);
    await assert.rejects(runtime.execute({ ...request, pageId: 'studio-image-video' }), /入口/);
    assert.equal(calls.length, 2);
});

test('configured image requests keep public settings but do not send hidden legacy values', async () => {
    const calls = [];
    globalThis.fetch = async (url, options) => { calls.push({ url, ...JSON.parse(options.body) }); return Response.json(managedResponse); };
    const data = { version: 1, businessId: 'studio-image', entry: 'text-to-image', configRevision: 'rev-2',
        parameters: { ratio: '4:3', style: '水墨' }, skills: [], tools: [], attachments: [] };
    const result = await runtime.execute({ pageId: 'studio', initial: true, input: '湖泊', data, snapshot: {},
        signal: new AbortController().signal });
    assert.equal(result.snapshot.ratio, '4:3');
    assert.match(calls[0].data.query, /水墨/);
    assert.equal(calls[0].data.parameters.style, '水墨');
    assert.equal(calls[0].data.parameters.duration, undefined);
    assert.equal(calls[0].data.parameters.sampleId, undefined);
});
