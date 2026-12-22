import type { OperationRecord } from '@agentstart/sdk/operation-history';
import type { RegisteredConversation } from '@agentstart/sdk/conversations';
import { videoAsset } from './assets';
import { maxReferences, normalizeStudioSettings, referenceRole, referenceRoles, type ReferenceRole, type StudioScenario } from './model';
import { normalizeArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';
import { referenceError, uploadReferenceImage } from './reference-upload';
import { findSample, samplePrompt, studioReferences, type StudioReference } from './references';
import { firstFrameId, frameSource, loadFirstFrame } from './video-generation';

export type Reference = { name: string; url?: string; file?: File; artifactId?: string };
export type ImageReference = Reference & { role: ReferenceRole };
export type StudioDraft = ReturnType<typeof normalizeStudioSettings> & {
    prompt: string;
    sample: StudioReference;
    reference?: Reference;
    images: ImageReference[];
    compositionId?: string;
    stylePicked?: boolean;
};

// The host remounts each page on navigation. Keep one unsent draft per scene
// for this workspace only. Files, prompts and temporary URLs never go to storage.
interface DraftStore {
    scenes: Map<string, StudioDraft>;
    last: Map<'image' | 'video', string>;
    incoming: Map<string, StudioDraft>;
}
const workspaces = new WeakMap<readonly RegisteredConversation[], DraftStore>();
export function draftsFor(workspace: readonly RegisteredConversation[]) {
    let drafts = workspaces.get(workspace);
    if (!drafts) {
        drafts = { scenes: new Map(), last: new Map(), incoming: new Map() };
        workspaces.set(workspace, drafts);
    }
    return drafts;
}

export function sampleFrame(sample: StudioReference): Reference {
    return { url: sample.image, name: sample.title };
}

export function imageReferences(draft: StudioDraft, scenario: StudioScenario): ImageReference[] {
    if (scenario.mode === 'image-video' && !draft.images.length && draft.reference)
        return [{ ...draft.reference, role: '主体' }];
    return draft.images;
}

export function addImages(current: ImageReference[], files: File[], replaceAt?: number) {
    const replacing = replaceAt === undefined ? undefined : current[replaceAt];
    if (replaceAt !== undefined && (!replacing || files.length !== 1)) throw new Error('请重新选择一张替换图片。');
    const next = current.filter((_, index) => index !== replaceAt);
    if (files.length + next.length > maxReferences) throw new Error(`最多使用 ${maxReferences} 张参考图，请减少选择或先移除一张。`);
    for (const file of files) {
        const warning = referenceError(file, false);
        if (warning) throw new Error(warning);
        if (next.some(item => item.file?.name === file.name && item.file.size === file.size && item.file.lastModified === file.lastModified))
            throw new Error('已添加同一张图片，请选择其他素材。');
        if (replacing && replaceAt !== undefined) {
            next.splice(replaceAt, 0, { file, name: file.name, role: replacing.role });
        } else {
            const role = referenceRoles.slice(0, maxReferences).find(role => !next.some(item => item.role === role));
            next.push({ file, name: file.name, role: role ?? referenceRole(undefined, next.length) });
        }
    }
    return next;
}

export function promptForUpload(scenario: StudioScenario, draft: StudioDraft) {
    if (draft.prompt !== scenario.prompt && draft.prompt !== samplePrompt(draft.sample, scenario.mode)) return draft.prompt;
    if (scenario.mode !== 'image') return '镜头缓慢推进，保持主体外观稳定，光影自然变化。';
    if (scenario.id === 'studio-cover') return '保留主体特征，整理背景，在画面上方留出标题空间。';
    if (scenario.id === 'studio-product') return '保留产品外观与包装细节，突出材质，使用干净的背景和柔和的侧光。';
    return '保留主体的外观与细节，统一场景的光影和色调，构图自然。';
}

export async function prepareImages(images: ImageReference[], signal: AbortSignal, progress: (step: number) => void) {
    if (images.length > maxReferences) throw new Error(`最多使用 ${maxReferences} 张参考图，请先移除多余的图片。`);
    const attachments: ArtifactFile[] = [];
    const executionId = `studio-reference-${crypto.randomUUID()}`;
    for (const [index, image] of images.entries()) {
        signal.throwIfAborted();
        progress(index + 1);
        if (image.artifactId) {
            attachments.push(await loadFirstFrame(image.artifactId, signal));
        } else {
            let file = image.file;
            if (!file) {
                if (!image.url) throw new Error('缺少参考图片，请重新上传。');
                const response = await fetch(image.url, { signal });
                if (!response.ok) throw new Error('参考图片读取失败，请上传本地图片。');
                const blob = await response.blob();
                file = new File([blob], `reference.${blob.type.split('/')[1] || 'png'}`, { type: blob.type || 'image/png' });
            }
            attachments.push(await uploadReferenceImage(file, signal, executionId, index));
        }
    }
    return attachments;
}

export function editorDraft(scenario: StudioScenario, values: Record<string, unknown> = {}): StudioDraft {
    const supplied = findSample(values.sampleId);
    const sample = supplied ?? findSample(scenario.sampleId) ?? studioReferences[0];
    const settings = normalizeStudioSettings(scenario.id, {
        ratio: values.ratio ?? supplied?.ratio,
        style: values.style ?? sample.style,
        duration: values.duration,
    });
    const files = Array.isArray(values.attachments) ? values.attachments : [];
    const roles = Array.isArray(values.referenceRoles) ? values.referenceRoles : [];
    const draft: StudioDraft = {
        ...settings, sample, images: [], stylePicked: !!values.style,
        prompt: typeof values.prompt === 'string' ? values.prompt
            : supplied ? samplePrompt(sample, scenario.mode) : scenario.prompt,
    };
    if (scenario.mode === 'image') {
        draft.images = files.flatMap((value, index) => {
            const file = normalizeArtifactFile(value);
            return file?.kind === 'image' ? [{
                artifactId: file.artifactId, url: frameSource(file.artifactId), name: file.filename,
                role: referenceRole(roles[index], index),
            }] : [];
        });
    }
    if (scenario.mode === 'image-video') {
        const id = firstFrameId(values);
        draft.reference = id ? { artifactId: id, url: frameSource(id), name: '已保存的首帧' } : sampleFrame(sample);
        if (id && !values.prompt) draft.prompt = scenario.prompt;
    } else if (scenario.mode === 'remix') {
        draft.reference = { name: '内置产品短片', url: videoAsset(5) };
    }
    return draft;
}

export function resultMedia(record?: OperationRecord) {
    if (!record) return;
    const data = record.snapshot?.generated === true ? record.snapshot :
        record.events.slice().reverse().flatMap(event => event.blocks ?? []).find(block => block.data.generated === true)?.data;
    if (!data) return;
    const video = data.mode ? data.mode !== 'image' : !!data.videoUrl;
    const files = Array.isArray(data.files) ? data.files : [];
    const file = files.find(item => item?.kind === (video ? 'video' : 'image'));
    const url = (video ? data.videoUrl : data.imageUrl) ?? file?.url;
    if (typeof url !== 'string' || !url) return;
    const artifactId = !video && file?.url === url ? firstFrameId({ attachments: [file] }) : undefined;
    return { url, video, artifactId };
}

export interface PreviewMedia {
    name: string;
    kind: string;
    url?: string;
    file?: File;
    video?: boolean;
    crop?: boolean;
    frameId?: string;
}

export function previewFor(scenario: StudioScenario, draft: StudioDraft, result?: ReturnType<typeof resultMedia>, active = 0): PreviewMedia {
    if (result) return {
        name: result.video ? '生成的视频' : '生成的图片', kind: '生成结果', url: result.url,
        video: result.video, frameId: result.artifactId,
    };
    const { reference, sample, duration } = draft;
    const image = draft.images[active] ?? draft.images[0];
    if (image) return { ...image, kind: scenario.mode !== 'image' && draft.images.length === 1 ? '参考首帧' : image.role };
    if (scenario.mode === 'image-video' || scenario.mode === 'remix') {
        const video = scenario.mode === 'remix';
        return {
            ...reference, video, name: reference?.name ?? (video ? '请选择参考原片' : '请选择首帧图片'),
            kind: video ? '参考原片' : '参考首帧',
        };
    }
    if (scenario.mode === 'video' && sample.id === 'citrus') {
        return { name: sample.title, kind: '内置样片', video: true, crop: true, url: videoAsset(duration) };
    }
    return { name: sample.title, kind: scenario.mode === 'image' ? '灵感示例' : '分镜参考', url: sample.image, crop: true };
}
