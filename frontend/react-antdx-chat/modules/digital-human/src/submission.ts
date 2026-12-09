import type { SubmissionTag } from '@agentstart/sdk/submission';
import { actors, templates } from './catalog';
import { restoreProject } from './model';
export function describeDigitalHuman(values: Record<string, unknown>): SubmissionTag[] {
    if (values.project) {
        const project = restoreProject(values.project);
        return [
            { label: '角色', value: actors.find(actor => actor.id === project.actorId)?.name ?? project.actorId, kind: 'parameter' },
            { label: '画幅', value: project.ratio, kind: 'parameter' },
            { label: '音色', value: project.voice || '默认音色', kind: 'parameter' },
            { label: '语速', value: `${project.rate}×`, kind: 'parameter' },
        ];
    }
    return [
        { label: '模板', value: templates.find(template => template.id === values.preset)?.name ?? String(values.preset ?? '默认模板'), kind: 'parameter' },
        { label: '画幅', value: String(values.ratio ?? '9:16'), kind: 'parameter' },
    ];
}
