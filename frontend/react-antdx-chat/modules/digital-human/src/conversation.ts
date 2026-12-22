import { invokeApplication } from '@agentstart/client/application-chat';
import { normalizeArtifactFile } from '@agentstart/sdk/artifacts';
import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import type { MessageData } from '@agentstart/sdk/submission';
import { describeDigitalHuman } from './submission';
import { Result } from './ConversationResult';
import { finishVideo, originalVideo } from './video-export';
import { ConversationToolbar as Toolbar } from './CreationToolbar';
import { freshProject, prepareCreation, restoreProject, generationSeconds, aiStyle } from './model';
import { frameKey, storeFrame } from './frame';
import { loadVideoModels, speechOptions } from './videoModels';
import { distinct, label, mediaLinks, previousTurns, redactLinks, references, startFresh } from './creative-brief';
import type { Reference, Plan } from './creative-brief';
import { linkReference, sampleVideo, visionImage } from './reference-media';

const placeholder = '描述内容和语气，例如“像朋友一样推荐这款坚果，讲到口感时放慢”。生成按用量计费。';
type Turn = Parameters<ConversationRuntime['execute']>[0];

async function invoke(turn: Turn, query: string, parameters: MessageData['parameters'], media: Reference[] = []) {
    const configured = turn.data?.configRevision ? { ...turn.data.parameters } : {};
    // Media preparation owns these keys. Pass its resolved references, never the editor's raw tray.
    delete configured.mediaInputs;
    delete configured.creationMode;
    const result = await invokeApplication({
        appCode: 'digital-human',
        query, conversationId: turn.conversationId, signal: turn.signal, onProgress: turn.onProgress, onTaskEvent: turn.onTaskEvent,
        attachments: media.map(({ artifactId,kind,role }) => ({ artifactId,kind,role })),
        data: { version: 1, businessId: 'digital-human', skills: [], tools: [], attachments: [],
            ...(turn.data?.configRevision ? { configRevision: turn.data.configRevision, display: turn.data.display } : {}),
            parameters: { ...configured, ...parameters } },
    }) as { answer?: string; outputs?: { answer?: unknown; plan?: Plan }; choices?: { message?: { content?: string } }[] };
    const answer = result.outputs?.answer ?? result.answer ?? result.choices?.[0]?.message?.content;
    let content = answer;
    if (typeof answer === 'string') {
        try { content = JSON.parse(answer); } catch { /* An ordinary clarification has no file. */ }
    }
    const value = content as { files?: unknown[]; error?:unknown; success?:boolean } | undefined;
    if (value?.success === false || value?.error) throw new Error('生成未成功，请在任务记录中核查原因。');
    return { plan:result.outputs?.plan, file:normalizeArtifactFile(value?.files?.[0]), answer };
}

async function prepareReferences(turn: Turn, current: Reference[], fresh: boolean, literal: boolean) {
    const { snapshot, input, history, signal, onProgress } = turn;
    const draft = restoreProject(snapshot.project);
    const query = redactLinks(input).trim();
    const before = previousTurns(fresh ? [] : history ?? [], fresh ? {} : snapshot);
    if (!fresh && draft.actorId === 'custom' && draft.portraitId)
        before.uploads.push({ kind:'image', artifactId:draft.portraitId, name:draft.portraitName || '我的人物', role:'portrait', origin:'upload' });
    const links = mediaLinks(input);
    if (!links.length && !current.length && before.lastLink && /(?:刚才|上次|之前|前面|上[一个]).{0,12}(?:链接|网址)/.test(query))
        links.push(before.lastLink);
    if (links.length > 3) throw new Error('一轮最多使用 3 个素材链接。');
    if (links.length) onProgress?.('正在读取链接素材');
    for (const link of links) current.push(await linkReference(link,signal));
    current = distinct(current);
    if (current.length > 3) throw new Error('一轮最多选择 3 份素材，请减少附件或链接。');
    const choices = distinct([...current,...before.results,...before.uploads]);
    const requestsVideo = /(?:原片|原视频|上一[版条个段]|刚才|刚刚|参考视频|视频里|上传的?视频|剪[辑掉]|保留|删[掉除]|替换|第.{0,8}秒|片段)/.test(query);
    const includeLast = requestsVideo && (!current.some(item=>item.kind === 'video') || /上一版|前一版|刚才生成/.test(query));
    const candidates = distinct([...current, ...(includeLast ? before.results.slice(0,1) : []),
        ...before.uploads.filter(r => !current.some(c => c.role === r.role && c.role !== 'auto')).slice(0,2)]);
    const samples = candidates.slice(0,4);
    const visualIds: string[] = [], visualOrder: string[] = [];
    onProgress?.(samples.some(r=>r.kind === 'video') ? '正在提取视频关键帧并核对素材' : '正在核对素材和创作要求');
    for (const [index,ref] of samples.entries()) {
        const available = Math.min(3, 6 - visualIds.length - (samples.length-index-1));
        if (ref.kind === 'video') await sampleVideo(ref, available, signal);
        const ids = ref.kind === 'video' ? ref.frames!.slice(0,available) : [await visionImage(ref,signal)];
        visualIds.push(...ids);
        visualOrder.push(...ids.map(()=>label(choices.indexOf(ref))));
    }
    const brief = {
        mode: literal ? 'literal' : fresh ? 'fresh' : 'auto', visualOrder,
        materials: choices.map(({origin,kind,role,duration,name},i)=>({
            ref:label(i), origin, kind, role, duration, name:redactLinks(name).slice(0,70),
        })),
        history: before.messages, previousScript: !fresh && !turn.initial ? redactLinks(draft.script).slice(0,280) : '',
    };
    const mediaIndex = Object.fromEntries(choices.map((ref,index) => [label(index), {
        id:ref.artifactId, kind:ref.kind, role:ref.role, origin:ref.origin,
        frame:ref.frames?.[0] ?? (ref.kind === 'video' ? '' : ref.artifactId), duration:ref.duration ?? 0,
    }]));
    return { query, choices, current, parameters:{
        brief:JSON.stringify(brief), mediaIndex, visualIds:visualIds.join(','),
        creationMode:brief.mode, requiredMedia:current.map((_,i)=>label(i)),
    } };
}

const execute: ConversationRuntime['execute'] = async turn => {
    const { input, initial, snapshot, data, signal, onProgress } = turn;
    signal.throwIfAborted();
    let draft = restoreProject(snapshot.project);
    if (initial && snapshot.captionOnly === true) {
        const original = originalVideo(snapshot);
        if (!original) throw new Error('请重新选择原片。');
        const output = await finishVideo(original, draft, signal, onProgress);
        const next = { ...snapshot, captionOnly: false, original: undefined, ...output };
        return { text: next.captionMode === 'fallback' ? '未能添加文字，已保留原片。' : '已更新视频文字。', data: next, snapshot: next };
    }
    const mode = snapshot.creationMode ?? data?.parameters.creationMode;
    const fresh = startFresh(input,mode);
    const literal = mode === 'literal';
    const current = distinct([...references(snapshot.mediaInputs,'current'), ...references(data?.parameters.mediaInputs,'current'),
        ...references(data?.attachments,'current'), ...references(snapshot.attachments,'current')]);
    const chat = !initial || snapshot.fromChat === true || current.length > 0;
    if (chat && fresh) draft = freshProject(draft);
    // Literal chat also uses the editor route, but only the editor supplies stage directions.
    if (chat) draft.direction = '';
    const needsPlan = chat && (!literal || current.length > 0 || mediaLinks(input).length > 0);
    if (!needsPlan) draft = prepareCreation({ ...draft, script:input }).snapshot.project;
    const catalog = await loadVideoModels(signal);
    const options = speechOptions(catalog, needsPlan ? 'chat' : 'editor', draft.videoModelId || '', draft.speaker);
    if (options.issue) throw new Error(options.issue);
    if (options.localOnly) delete draft.videoModelId;
    const { minSeconds, maxSeconds } = options.limits;
    const context = needsPlan
        ? await prepareReferences(turn,current,fresh,literal) : undefined;
    if (!context && (generationSeconds(draft, minSeconds) > maxSeconds || draft.script.length > 200))
        throw new Error(`当前模型单段最长 ${maxSeconds} 秒，请返回编辑器分段生成或切换模型。`);
    onProgress?.('正在准备人物首帧');
    const key = frameKey(draft);
    const portraitId = !fresh && snapshot.frameKey === key && typeof snapshot.frameId === 'string'
        ? snapshot.frameId : await storeFrame(draft,signal);
    signal.throwIfAborted();
    onProgress?.(context ? '正在理解画面和创作要求' : '正在提交配音与视频生成任务');
    // A single by-code invocation owns the entire run, including clarification, video generation and editing.
    const style = aiStyle(draft.speaker);
    const entry = context ? 'DIGITAL_HUMAN_CHAT' : 'DIGITAL_HUMAN';
    const { plan,file,answer } = await invoke(turn,context?.query ?? draft.script,{
        generationMode:style ? `${entry}_AI` : entry, portraitId,
        ...(draft.direction ? { direction:draft.direction } : {}),
        ...(draft.videoModelId ? { videoModelId:draft.videoModelId } : {}),
        ...(options.switchable ? { speechMin:minSeconds, speechMax:maxSeconds } : {}),
        ...(style ? { speechStyle:style.direction } : { voice:draft.speaker, rate:'1' }),
        ...context?.parameters,
    },context?.current);
    const pick = (slot?:string)=>context?.choices.find((_,i)=>label(i) === slot);
    const actor = pick(plan?.portrait), product = pick(plan?.product), base = pick(plan?.base);
    const selected = distinct([actor,product,base,...context?.current ?? []].filter((r):r is Reference=>!!r));
    const optionsSnapshot = data?.configRevision ? { invocation: snapshot.invocation } : {};
    if (plan?.action === 'CLARIFY' || plan?.action === 'REPLY') {
        const next = { ...optionsSnapshot,project:draft,references:selected,pageId:'digital-human',frameId:portraitId,frameKey:key };
        return { text:plan.reply || String(answer || '请补充素材和创作要求。'), snapshot:next, data:{discussion:true} };
    }
    if (style && !file && typeof answer === 'string' && answer.includes('本次没有提交生成任务'))
        throw new Error('当前应用未启用 AI 智能配音，本次未生成视频。请切换到指定音色，或联系管理员发布新版流程。');
    if (file?.kind !== 'video') throw new Error('应用未返回已存储的视频，请先在成果库确认任务结果，避免重复生成。');
    const edited = !!base;
    const project = { ...draft, script:plan ? plan.script || '' : draft.script,title:plan?.title || draft.title };
    if (actor && plan?.portraitId) {
        Object.assign(project,{actorId:'custom', portraitId:plan.portraitId, portraitName:actor.name,
            background:'original',actorScale:100,customPhoto:null});
    }
    if (edited) { project.headline = ''; project.subtitle = { ...project.subtitle,enabled:false }; }
    const frame = { frameKey:frameKey(project),frameId:plan?.portraitId || portraitId };
    const output = await finishVideo(file, project, signal, onProgress);
    const multi = initial && typeof snapshot.fullScript === 'string' ? { fullScript:snapshot.fullScript,takeIndex:snapshot.takeIndex } : {};
    const performed = style && (plan?.action === 'GENERATE' || plan?.action === 'REPLACE');
    const detail = plan ? {
        action:plan.action, start:plan.start, end:plan.end, product:product?.name, original:base?.name,
        ...(performed ? { delivery:plan.delivery, targetSeconds:plan.targetSeconds } : {}),
    } : undefined;
    const next = { ...multi,...optionsSnapshot,project,pageId:'digital-human',...frame,...output,references:selected,detail };
    const text = output.captionMode === 'fallback' ? '未能添加文字，已保留原片。' : edited ? '已按指定区间生成新版本，原片保留在成果库。' : product
        ? '已将商品素材与人物口播合成，成片已保存至成果库。' : '数字人视频已生成并保存至成果库。';
    return { text,snapshot:next,data:next };
};

export default { Result, Toolbar, placeholder, describe: describeDigitalHuman, execute } satisfies ConversationRuntime;
