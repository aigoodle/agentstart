import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { aiStyle } from './model';

export type Entry = 'editor' | 'chat';
export interface SpeechLimits { minSeconds: number; maxSeconds: number }
export interface VideoChoice {
    id: string; name: string; provider: string;
    capabilities: SpeechLimits & { nativeSpeech: boolean; fixedVoice: boolean };
}
export interface ModelCatalog {
    models: VideoChoice[];
    routes: Array<{ entry: Entry; smart: boolean; switchable: boolean; defaultId: string; voices: string[] }>;
}
export const fallbackLimits = { minSeconds: 3, maxSeconds: 15 };
export async function loadVideoModels(signal: AbortSignal): Promise<ModelCatalog | undefined> {
    const response = await fetch('/chatapi/agent-start/internal/apps/by-code/digital-human/digital-human-models', {
        headers: getHostAuthHeaders(), signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]), cache: 'no-store',
    });
    if (response.status === 404) return;
    if (!response.ok) throw new Error('无法读取视频模型，请检查登录状态和网络后重试。');
    const body = await response.json();
    if (body.code !== 'ok' || !Array.isArray(body.data?.models) || !Array.isArray(body.data?.routes))
        throw new Error('视频模型配置不可用，请稍后重试或联系管理员。');
    return body.data;
}

export function speechOptions(catalog: ModelCatalog | undefined, entry: Entry, id: string, speaker: string) {
    const routes = catalog?.routes.filter(route => route.entry === entry) ?? [];
    const route = routes.find(item => item.smart === !!aiStyle(speaker));
    const models = catalog?.models ?? [];
    // A project saved before a switch to a local-only workflow can still contain the cloud model ID.
    const localOnly = !!route && !route.switchable && models.some(item =>
        item.id === route.defaultId && item.provider === 'local-avatar');
    if (localOnly) id = '';
    const model = models.find(item => item.id === (id || route?.defaultId));
    const limits = model?.capabilities ?? fallbackLimits;
    const switchable = routes.some(item => item.switchable);
    const voices = routes.find(item => !item.smart)?.voices;
    let issue = '';
    if (!catalog && id) issue = '无法核对所选模型，请更新服务或切回跟随流程。';
    else if (!catalog && aiStyle(speaker)) issue = '当前服务未提供 AI 配音配置，请先选指定音色或更新服务。';
    else if (catalog && !route) issue = aiStyle(speaker)
        ? '已发布流程未启用 AI 智能配音，请选择指定音色或发布新版流程。'
        : '已发布流程未配置指定音色，请选择 AI 智能配音。';
    else if (id && !route?.switchable) issue = '当前流程未开放模型切换，请改为跟随流程。';
    else if (id && !model) issue = '上次选择的模型已停用或不可用，请重新选择。';
    else if (catalog && !model) issue = switchable
        ? '流程默认模型无法用于当前口播，请指定可用的视频模型。'
        : '当前流程没有可用的口播模型，请联系管理员检查模型配置。';
    else if (model && aiStyle(speaker) && !model.capabilities.nativeSpeech)
        issue = '该模型不支持 AI 智能配音，请选择指定音色或切换模型。';
    else if (model && !aiStyle(speaker) && !model.capabilities.fixedVoice)
        issue = '该模型不支持指定音色，请选上方的 AI 风格或切换模型。';
    else if (!aiStyle(speaker) && voices && !voices.includes(speaker))
        issue = voices.length ? '当前语音模型不支持该音色，请重新选择。' : '指定音色暂不可用，请检查语音模型或选择 AI 智能配音。';
    return { model, models, switchable, limits, issue, voices, id, localOnly };
}
