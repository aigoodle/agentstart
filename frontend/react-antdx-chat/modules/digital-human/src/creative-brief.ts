import type { OperationEvent } from '@agentstart/sdk/operation-history-model';
import type { MediaInput } from './chat-media';

export type Reference = MediaInput & {
    origin: 'current' | 'link' | 'upload' | 'result';
    duration?: number;
    frames?: string[];
};
export type Action = 'GENERATE' | 'REPLACE' | 'SPLICE' | 'TRIM' | 'CUT' | 'OVERLAY' | 'CLARIFY' | 'REPLY';
export interface Plan {
    action: Action;
    base?: string;
    product?: string;
    portrait?: string;
    portraitId?: string;
    start: number;
    end: number;
    script: string;
    title: string;
    direction: string;
    delivery?: string;
    targetSeconds?: number;
    reply: string;
}

const idPattern = /^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/;
const links = /https?:\/\/[^\s<>"'，。！？、；（）【】]+|\/(?:chatapi\/)?agent-start\/artifacts\/(?:[1-9][0-9]{0,18}|[a-f0-9]{64})\/content(?:\?download=true)?/gi;
export function mediaLinks(text: string) {
    return [...new Set((text.match(links) ?? []).map(url => url.replace(/[),.;\]]+$/, '')))];
}
export function redactLinks(text: string) {
    return text.replace(links, '（素材链接）').replace(/data:[^\s]+/gi, '（内嵌数据）');
}
export function startFresh(text: string, mode: unknown) {
    return mode === 'fresh' || /从头(开始|创作|生成|重做)|另起炉灶|(?:抛弃|丢弃|不要|忽略|忘掉|不(?:再)?(?:用|沿用|参考|要用|要参考))\s*(?:之前|上[一个]|刚才|原来|旧|以前|前面|原片|历史)/.test(text);
}

export function references(value: unknown, origin: Reference['origin']): Reference[] {
    if (!Array.isArray(value)) return [];
    return value.flatMap(item => {
        if (!item || !idPattern.test(item.artifactId) || typeof item.artifactId !== 'string'
            || !['image', 'video'].includes(item.kind)) return [];
        const role = ['portrait','product','source'].includes(item.role) ? item.role : 'auto';
        const name = String(item.name || item.filename || (item.kind === 'image' ? '参考图' : '参考视频')).slice(0,160);
        return [{ artifactId: item.artifactId, name, kind: item.kind, role, origin }];
    });
}
export function distinct(items: Reference[]) {
    return items.filter((ref, index) => items.findIndex(x => x.artifactId === ref.artifactId) === index);
}

/** Only consult this operation. Never let a fresh start revive old files on later turns. */
export function previousTurns(history: OperationEvent[], snapshot: Record<string, unknown>) {
    const uploads: Reference[] = [];
    const results: Reference[] = [];
    const messages: string[] = [];
    const priorLinks: string[] = [];
    const latest = references(snapshot.files, 'result');
    const known = Array.isArray(snapshot.references) ? snapshot.references : [];
    for (const item of known) {
        if (!item) continue;
        const type = item.origin === 'result' ? 'result' : 'upload';
        (type === 'result' ? results : uploads).push(...references([item], type));
    }
    for (const event of [...history].reverse()) {
        if (event.role === 'assistant') {
            for (const block of event.blocks ?? []) {
                results.push(...references(block.data.files, 'result'));
                // Link imports aren't local file uploads. Keep them available even after a second edit.
                if (Array.isArray(block.data.references))
                    uploads.push(...references(block.data.references.filter(item => item?.origin !== 'result'), 'upload'));
                const project = block.data.project as { script?: string } | undefined;
                if (project?.script) messages.push('上一条作品口播 ' + redactLinks(project.script).slice(0,220));
            }
        } else {
            uploads.push(...references(event.data?.parameters.mediaInputs, 'upload'), ...references(event.data?.attachments, 'upload'));
            priorLinks.push(...mediaLinks(event.text));
            messages.push('此前用户要求 ' + redactLinks(event.text).slice(0,240));
            if (startFresh(event.text, event.data?.parameters.creationMode)) break;
        }
    }
    const cache = (ref: Reference) => {
        const item = known.find(r => r?.artifactId === ref.artifactId);
        if (item && Array.isArray(item.frames) && item.frames.every((id: string) => idPattern.test(id))) {
            ref.frames = item.frames.slice(0,3);
            ref.duration = item.duration;
        }
        return ref;
    };
    return {
        uploads: distinct(uploads).slice(0,5).map(cache),
        results: distinct([...latest, ...results]).slice(0,4).map(cache),
        messages: messages.slice(0,6).reverse(),
        lastLink: priorLinks[0],
    };
}

export const label = (i: number) => 'M' + (i+1);
