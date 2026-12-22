import type { ConversationExtension } from '@agentstart/sdk/conversations';
import { createMessageData, type SubmissionTag } from '@agentstart/sdk/submission';
import { actors, templates } from './catalog';
import { defaultSpeaker, speechPace, freshProject, restoreProject, speakerName, submittedProject } from './model';
import { startFresh } from './creative-brief';

/** Only the editor submits a take. A chat instruction must not inherit the last video's script or files. */
export const buildSubmission: NonNullable<ConversationExtension['buildSubmission']> = ({ input, snapshot, initial, data }) => {
    if (initial && snapshot.captionOnly === true) return createMessageData({
        businessId: 'digital-human:creation', parameters: {},
    });
    const fromChat = !initial || snapshot.fromChat === true;
    const creationMode = snapshot.creationMode ?? data?.parameters.creationMode ?? 'auto';
    const fresh = fromChat && startFresh(input, creationMode);
    const draft = restoreProject(snapshot.project);
    const project = fresh ? freshProject(draft) : submittedProject(draft);
    // The message text holds the current chat input, including instructions that are not a voiceover.
    if (fromChat) {
        project.script = '';
        project.direction = '';
    }
    const extra = fromChat
        ? { fromChat, creationMode, mediaInputs: data?.parameters.mediaInputs ?? snapshot.mediaInputs ?? [] }
        : typeof snapshot.fullScript === 'string' && typeof snapshot.takeIndex === 'number'
            ? { fullScript: snapshot.fullScript, takeIndex: snapshot.takeIndex } : {};
    return createMessageData({
        businessId: data?.businessId ?? 'digital-human:creation', configRevision: data?.configRevision,
        parameters: { ...(data?.configRevision ? data.parameters : {}), project, ...extra },
        attachments: data?.attachments, tags: (data?.configRevision || !fresh) && data?.display?.tags || describeDigitalHuman({ project }),
    });
};

export function describeDigitalHuman(values: Record<string, unknown>): SubmissionTag[] {
    if (values.project) {
        const project = restoreProject(values.project);
        return [
            { label: '预设角色', value: actors.find(actor => actor.id === project.actorId)?.name ?? project.portraitName ?? "我的人物", kind: 'parameter' },
            { label: '画幅', value: project.ratio, kind: 'parameter' },
            { label: '音色', value: speakerName(project.speaker), kind: 'parameter' },
            { label: '视频语速', value: speechPace(project.speaker), kind: 'parameter' },
        ];
    }
    return [
        { label: '模板', value: templates.find(template => template.id === values.preset)?.name ?? String(values.preset ?? '默认模板'), kind: 'parameter' },
        { label: '画幅', value: String(values.ratio ?? '9:16'), kind: 'parameter' },
        { label: '音色', value: speakerName(String(values.speaker ?? defaultSpeaker)), kind: 'parameter' },
    ];
}
