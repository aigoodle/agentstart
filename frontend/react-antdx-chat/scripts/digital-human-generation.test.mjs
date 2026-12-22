import { afterEach, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { build, runnerImport } from 'vite';

const { module: model } = await runnerImport(fileURLToPath(new URL('../modules/digital-human/src/model.ts', import.meta.url)),
    { configFile: false, envFile: false });
const [{ output }] = await build({
    configFile: false, logLevel: 'silent', envFile: false,
    resolve: { conditions: ['source', 'browser', 'module'] },
    plugins: [{
        name: 'mock-editor-dom',
        load(id) {
            if (id.endsWith('/CreationToolbar.tsx')) return 'export const ConversationToolbar = null';
            if (id.endsWith('/ConversationResult.tsx')) return 'export const Result = null';
            if (id.endsWith('/digital-human/src/frame.ts')) return `export const frameKey = p => p.actorId + p.ratio;
                export const storeFrame = async p => { globalThis.framesPrepared++; return '987'; };`;
        },
    }],
    build: { write: false, minify: false, lib: {
        entry: fileURLToPath(new URL('../modules/digital-human/src/conversation.ts', import.meta.url)), formats: ['es'],
    } },
});
const runtime = (await import(`data:text/javascript;base64,${Buffer.from(output[0].code).toString('base64')}`)).default;
const original = globalThis.fetch;
let completeChat, catalog, captionRequest;
beforeEach(() => {
    catalog = {
        models: [
            {id:'main',name:'main',provider:'default',capabilities:{nativeSpeech:true,fixedVoice:true,minSeconds:3,maxSeconds:15}},
            {id:'fast',name:'fast',provider:'other',capabilities:{nativeSpeech:true,fixedVoice:false,minSeconds:4,maxSeconds:12}},
        ],
        routes:['editor','chat'].flatMap(entry => [true,false].map(smart =>
            ({entry,smart,switchable:true,defaultId:'main',voices:smart ? [] : model.speakers.map(item => item.id)}))),
    };
    captionRequest = async () => new Response(null, { status: 503 });
    globalThis.fetch = async (path, options) => path.endsWith('/captions') ? captionRequest(path, options) : path.endsWith('/digital-human-models')
        ? Response.json({code:'ok',data:catalog}) : completeChat(path, options);
});
afterEach(() => { globalThis.fetch = original; delete globalThis.framesPrepared; });
const ready = { artifactId: '123', kind: 'video', url: '/agent-start/artifacts/123/content' };
const request = { input: '大家好！欢迎跟我走进这片雪山。', initial: true, conversationId: 'take-1',
    snapshot: { project: { ...model.createProject(), actorId: 'custom', portraitId: '456', speaker: 'Ethan', rate: 1.5 } },
    signal: new AbortController().signal };
function sse(events) {
    return new Response(events.map(([key, payload]) => 'event: ' + key + '\ndata: ' + JSON.stringify(payload) + '\n\n').join(''),
        { headers: { 'Content-Type': 'text/event-stream' } });
}
const complete = files => sse([['node_progress', { status: 'QUEUED' }],
    ['workflow_finished', { status: 'succeeded', outputs: { answer: { files } } }]]);
test('a local-only workflow drops the saved cloud override from old projects', async () => {
    catalog.models[0].provider = 'local-avatar';
    catalog.routes.forEach(route => { route.switchable = false; });
    const sent = [];
    completeChat = async (_url, options) => {
        sent.push(JSON.parse(options.body).data.parameters);
        return complete([ready]);
    };
    for (const speaker of ['Cherry', 'auto']) {
        const project = { ...model.createProject(), speaker, videoModelId: 'old-cloud-id' };
        const result = await runtime.execute({ ...request, snapshot: { project } });
        assert.ok(!('videoModelId' in sent.at(-1)));
        assert.equal(result.snapshot.project.videoModelId, undefined);
    }
});
test('invokes the digital human application with a frame ID, verbatim text and speech settings; editing text reuses the frame', async () => {
    globalThis.framesPrepared = 0;
    const calls = [], progress = [];
    completeChat = async (url, options) => {
        assert.equal(url, '/chatapi/agent-start/internal/apps/by-code/digital-human/chat/completions');
        calls.push(JSON.parse(options.body));
        return complete([ready]);
    };
    const first = await runtime.execute({ ...request, onProgress: value => progress.push(value) });
    assert.equal(calls[0].stream, true);
    assert.equal(calls[0].timeout_ms, 3900000);
    assert.equal(calls[0].data.query, request.input);
    assert.deepEqual(calls[0].data.parameters, { generationMode: 'DIGITAL_HUMAN', portraitId: '987', speechMin:3, speechMax:15, rate: '1', voice: 'Ethan' });
    assert.equal(first.snapshot.project.rate, 1.5, 'retain local speech preference in the editable draft');
    assert.equal(runtime.describe(first.snapshot).find(item => item.label === '视频语速').value, '常速');
    assert.ok(progress.includes('视频任务排队中'));
    assert.deepEqual(first.data.files, [ready]);
    const next = '换一段全新的文案，探索春天的花园。';
    await runtime.execute({ ...request, initial: false, input: next, snapshot: { ...first.snapshot, creationMode: 'literal' } });
    assert.equal(calls[1].data.query, next);
    assert.equal(calls[1].conversation_id, calls[0].conversation_id);
    assert.equal(globalThis.framesPrepared, 1);
    await runtime.execute({ ...request, initial: false, snapshot: { ...first.snapshot, creationMode: 'literal', project: { ...first.snapshot.project, ratio: '16:9' } } });
    assert.equal(globalThis.framesPrepared, 2);
});
test('only the editor sends stage directions, independently of narration and voice settings', async () => {
    const direction = '直视镜头，轻轻点头。';
    let sent;
    completeChat = async (_url, options) => {
        sent = JSON.parse(options.body).data;
        return complete([ready]);
    };
    for (const speaker of ['Ethan', 'ai-story']) {
        const project = { ...model.createProject(), speaker, direction };
        const { snapshot } = await runtime.execute({ ...request, snapshot: { project } });
        assert.equal(sent.query, request.input);
        assert.equal(sent.parameters.direction, direction);
        assert.equal(snapshot.project.direction, direction);
        if (speaker === 'Ethan') assert.equal(sent.parameters.voice, speaker);
        else assert.equal(sent.parameters.speechStyle, model.aiStyle(speaker).direction);
        for (const creationMode of ['auto', 'literal']) {
            await runtime.execute({ ...request, initial: false, snapshot: { ...snapshot, creationMode } });
            assert.ok(!('direction' in sent.parameters));
        }
    }
    await runtime.execute({ ...request, snapshot: { project: { ...model.createProject(), direction: '  ' } } });
    assert.ok(!('direction' in sent.parameters));
});

test('AI creation routes speech style independently of device voice and playback speed', async () => {
    const sent = [];
    completeChat = async (_url, options) => {
        sent.push(JSON.parse(options.body).data);
        return complete([ready]);
    };
    for (const style of model.aiStyles) {
        const project = { ...model.createProject(), speaker: style.id, voice: 'local', rate: 0.6 };
        const first = await runtime.execute({ ...request, snapshot: { project } });
        assert.deepEqual(sent.at(-1).parameters, {
            generationMode: 'DIGITAL_HUMAN_AI', portraitId: '987', speechMin:3, speechMax:15, speechStyle: style.direction,
        });
        assert.equal(sent.at(-1).query, request.input);
        assert.equal(runtime.describe(first.snapshot).find(item => item.label === '视频语速').value, 'AI 自动');
        await runtime.execute({ ...request, snapshot: { project, fromChat: true, creationMode: 'fresh' } });
        const { parameters } = sent.at(-1);
        assert.equal(parameters.generationMode, 'DIGITAL_HUMAN_CHAT_AI');
        assert.equal(parameters.speechStyle, style.direction);
        assert.ok(!('voice' in parameters) && !('rate' in parameters));
    }
    const state = { ...request, snapshot: { project: model.createProject() } };
    await assert.rejects(runtime.execute({ ...state, input: '风'.repeat(59) }), /分段/);
    assert.equal(sent.length, model.aiStyles.length * 2);
});

test('a selected model is rechecked before uploading, supports only declared modes, and carries its limits', async () => {
    globalThis.framesPrepared = 0;
    const sent = [];
    completeChat = async (_url, options) => {
        sent.push(JSON.parse(options.body).data.parameters);
        return complete([ready]);
    };
    const project = { ...model.createProject(), videoModelId:'fast' };
    const turn = { ...request, snapshot:{project} };
    await assert.rejects(runtime.execute({...turn, input:'字'.repeat(47)}), /分段/);
    await assert.rejects(runtime.execute({...turn, snapshot:{project:{...project, speaker:'Ethan'}}}), /不支持指定音色/);
    await assert.rejects(runtime.execute({...turn, snapshot:{project:{...project, videoModelId:'disabled'}}}), /已停用/);
    assert.equal(globalThis.framesPrepared, 0);
    assert.equal(sent.length, 0);
    const first = await runtime.execute(turn);
    assert.equal(first.snapshot.project.videoModelId, 'fast');
    await runtime.execute({...turn, initial:false, input:'从头创作一段坚果广告', snapshot:{project,creationMode:'fresh'}});
    for (const args of sent) {
        assert.equal(args.videoModelId, 'fast');
        assert.equal(args.speechMin, 4);
        assert.equal(args.speechMax, 12);
        assert.ok(!('voice' in args) && !('rate' in args));
    }
    catalog.routes = catalog.routes.filter(item => !item.smart);
    await assert.rejects(runtime.execute(turn), /未启用 AI/);
    assert.equal(sent.length, 2);
});
test('a previous workflow cannot silently substitute a fixed voice for AI', async () => {
    let calls = 0;
    completeChat = async () => {
        calls++;
        return sse([['workflow_finished', { status: 'succeeded', outputs: { answer: '本次没有提交生成任务。' } }]]);
    };
    await assert.rejects(runtime.execute({ ...request, snapshot: { project: model.createProject() } }), /未启用 AI/);
    assert.equal(calls, 1);
});

test('invalid, cancelled and oversized requests stop before uploading or invoking the model', async () => {
    globalThis.framesPrepared = 0;
    completeChat = async () => assert.fail('unexpected request');
    await assert.rejects(runtime.execute({ ...request, input: ' ' }), /口播文案/);
    await assert.rejects(runtime.execute({ ...request, input: '雪山'.repeat(39) }), /分段/);
    await assert.rejects(runtime.execute({ ...request, signal: AbortSignal.abort() }), { name: 'AbortError' });
    assert.equal(globalThis.framesPrepared, 0);
});
test('editor and fresh chat send exact voice IDs, not sample URLs or device voices', async () => {
    const sent = [];
    completeChat = async (_url, options) => {
        sent.push(JSON.parse(options.body).data.parameters);
        return complete([ready]);
    };
    for (const [speaker, fromChat] of [['Radio Gol', false], ['Kiki', true]]) {
        const project = { ...model.createProject(), speaker, voice: 'local-voice' };
        const result = await runtime.execute({ ...request, snapshot: { project, fromChat, creationMode: fromChat ? 'fresh' : 'literal' } });
        assert.equal(sent.at(-1).voice, speaker);
        assert.equal(sent.at(-1).generationMode, fromChat ? 'DIGITAL_HUMAN_CHAT' : 'DIGITAL_HUMAN');
        assert.equal(result.snapshot.project.speaker, speaker);
    }
    assert.doesNotMatch(JSON.stringify(sent), /local-voice|\.wav/);
});
test('rejects unfinished, signed or non-video results and preserves terminal errors without retrying', async () => {
    let calls = 0;
    for (const file of [{ ...ready, status: 'PENDING' }, { ...ready, kind: 'image' }, { ...ready, url: 'https://store.invalid/video?signature=x' }]) {
        completeChat = async () => { calls++; return complete([file]); };
        await assert.rejects(runtime.execute(request), /未返回已存储的视频/);
    }
    completeChat = async () => { calls++; return sse([['message', { choices: [{ finish_reason: 'error' }] }],
        ['workflow_finished', { status: 'failed', error: '配音超过 15 秒' }]]); };
    await assert.rejects(runtime.execute(request), /配音超过 15 秒/);
    completeChat = async () => { calls++; return sse([['workflow_started', {}]]); };
    await assert.rejects(runtime.execute(request), /不要重复提交/);
    assert.equal(calls, 5);
});

test('a sales brief and attachment go to a single by-code turn and use the returned script and final video', async () => {
    const image = { artifactId:'721', kind:'image', name:'核桃.png', role:'product' };
    const plan = { action:'GENERATE', title:'下午茶', product:'M1', script:'下午犯馋，来一把坚果吧。', delivery:'开场轻快，结尾放慢', targetSeconds:5 };
    const calls = [];
    completeChat = async (path, options) => {
        if(path.endsWith('/artifacts/721/file')) return Response.json({code:'ok',data:{kind:'image',artifactId:'721',byteSize:1300}});
        calls.push({path,body:JSON.parse(options.body)});
        return sse([['workflow_finished', {status:'succeeded',outputs:{answer:{files:[ready]},plan}}]]);
    };
    const turn = await runtime.execute({ ...request, initial:false, input:'我要卖坚果，请根据图片做个讲解视频。',
        snapshot:{project:model.createProject(),mediaInputs:[image]} });
    assert.equal(calls.length,1);
    assert.equal(calls[0].path,'/chatapi/agent-start/internal/apps/by-code/digital-human/chat/completions');
    const {attachments,parameters} = calls[0].body.data;
    assert.equal(attachments[0].artifactId,image.artifactId);
    assert.equal(parameters.mediaIndex.M1.id,image.artifactId);
    assert.equal(parameters.visualIds,image.artifactId);
    assert.deepEqual(parameters.requiredMedia,['M1']);
    assert.equal(turn.snapshot.project.script,plan.script);
    assert.equal(turn.snapshot.detail.delivery,plan.delivery);
    assert.equal(turn.snapshot.detail.targetSeconds,5);
    assert.equal(turn.data.files[0].artifactId,ready.artifactId);
    assert.ok(!('mediaInputs' in turn.snapshot));
});

test('history supplies previous upload and result as distinct IDs, while fresh does not leak old media or copy',async()=>{
    const history=[
        {role:'user',text:'之前的商品',data:{parameters:{mediaInputs:[{kind:'image',artifactId:'721',role:'product'}]}}},
        {role:'assistant',blocks:[{data:{files:[ready],project:{script:'上一版的广告词'}}}]},
    ];
    const bodies=[];
    completeChat=async (_path,options)=>{
        if(_path.endsWith('/artifacts/721/file')) return Response.json({code:'ok',data:{kind:'image',artifactId:'721',byteSize:1300}});
        bodies.push(JSON.parse(options.body).data);
        return sse([['workflow_finished',{status:'succeeded',outputs:{answer:'需要哪些调整？',plan:{action:'CLARIFY',reply:'需要哪些调整？'}}}]]);
    };
    const state={...request,history,initial:false,snapshot:{project:model.createProject()}};
    const result=await runtime.execute({...state,input:'沿用上传素材。'});
    assert.equal(result.data.discussion,true);
    assert.equal(bodies[0].parameters.mediaIndex.M1.id,'123');
    assert.equal(bodies[0].parameters.mediaIndex.M2.id,'721');
    assert.deepEqual(bodies[0].parameters.requiredMedia,[]);
    await runtime.execute({...state,input:'抛弃之前的视频，重新做一版。'});
    assert.deepEqual(bodies[1].parameters.mediaIndex,{});
    assert.equal(bodies[1].parameters.visualIds,'');
    assert.doesNotMatch(bodies[1].parameters.brief,/上一版的广告词|之前的商品/);
    assert.equal(bodies.length,2);
});

test('older chat links are resolved by owned ID and not sent to the planner as URLs',async()=>{
    const oldWindow=globalThis.window;
    const bodies=[];
    globalThis.window={location:{origin:'http://localhost:5073'}};
    try {
        completeChat=async(path,options)=>{
            if(path.endsWith('/artifacts/721/file'))return Response.json({code:'ok',data:{
                artifactId:'721',status:'READY',kind:'image',filename:'杏仁.jpg',byteSize:2400}});
            bodies.push(JSON.parse(options.body).data);
            return sse([['workflow_finished',{status:'succeeded',outputs:{plan:{action:'REPLY',reply:'好的。'},answer:'好的。'}}]]);
        };
        await runtime.execute({...request,initial:false,snapshot:{project:model.createProject()},
            input:'上次发的链接里是什么商品？',history:[{role:'user',text:'请看 /agent-start/artifacts/721/content'}]});
        assert.equal(bodies[0].attachments[0].artifactId,'721');
        assert.equal(bodies[0].parameters.mediaIndex.M1.origin,'link');
        assert.doesNotMatch(bodies[0].parameters.brief,/artifacts\/721/);
    } finally {
        if (oldWindow === undefined) delete globalThis.window;
        else globalThis.window=oldWindow;
    }
});

test('configured digital human adds public choices beside the existing voice settings', async () => {
    let sent;
    completeChat = async (_url, options) => { sent = JSON.parse(options.body).data; return complete([ready]); };
    const invocation = { writerModel: 'standard', level: 0, enabled: false };
    const output = await runtime.execute({ ...request, snapshot: { ...request.snapshot, invocation },
        data: { version: 1, businessId: 'digital-human', configRevision: 'rev-7',
            parameters: { ...invocation, mediaInputs: [] }, skills: [], tools: [], attachments: [] } });
    assert.equal(sent.configRevision, 'rev-7');
    assert.equal(sent.parameters.voice, 'Ethan');
    assert.equal(sent.parameters.writerModel, 'standard');
    assert.equal(sent.parameters.enabled, false);
    assert.equal(sent.parameters.level, 0);
    assert.equal(sent.parameters.mediaInputs, undefined);
    assert.deepEqual(output.snapshot.invocation, invocation);
});

test('automatic captioning sends normalized script cues, preserves original and reuses it for style changes', async () => {
    let generated = 0;
    const requests = [];
    completeChat = async () => { generated++; return complete([ready]); };
    const final = { ...ready, artifactId:'888', url:'/agent-start/artifacts/888/content' };
    captionRequest = async (path, options) => {
        requests.push({path, body: JSON.parse(options.body)});
        return Response.json({code:'ok', data:final});
    };
    const stages = [];
    const turn = await runtime.execute({ ...request, onProgress: stage => stages.push(stage) });
    assert.equal(turn.data.captionMode, 'burned');
    assert.deepEqual(turn.snapshot.files, [final]);
    assert.deepEqual(turn.snapshot.original, ready);
    assert.equal(stages.at(-1), '正在添加字幕…');
    const { cues } = requests[0].body;
    assert.equal(cues[0].startFraction, 0);
    assert.equal(cues.at(-1).endFraction, 1);
    assert.equal(cues.map(cue => cue.text).join(''), request.input);
    const project = { ...turn.snapshot.project, headline:'测试', subtitle: { ...turn.snapshot.project.subtitle, enabled:false } };
    const changed = await runtime.execute({ ...request, snapshot: { ...turn.snapshot, project, captionOnly:true } });
    assert.equal(changed.data.captionOnly, false);
    assert.equal(requests[1].path, '/chatapi/agent-start/digital-human/video/123/captions');
    assert.deepEqual(requests[1].body.cues, []);
    assert.equal(requests[1].body.headline, '测试');
    const raw = await runtime.execute({ ...request, snapshot: { ...turn.snapshot, captionOnly:true, project:{ ...project, headline:'' } } });
    assert.deepEqual(raw.data.files, [ready]);
    assert.equal(raw.data.captionMode, 'none');
    assert.equal(requests.length, 2);
    assert.equal(generated, 1);
});

test('a failed caption job keeps the raw video; cancellation never reports a finished result', async () => {
    completeChat = async () => complete([ready]);
    const result = await runtime.execute(request);
    assert.equal(result.data.captionMode, 'fallback');
    assert.deepEqual(result.data.files, [ready]);
    const controller = new AbortController();
    captionRequest = async () => { controller.abort(); throw controller.signal.reason; };
    await assert.rejects(runtime.execute({ ...request, signal: controller.signal }), { name: 'AbortError' });
});
