import type { CreationInput } from '@agentstart/sdk/creation';
import { createProject, restoreProject, subtitleStyles } from './model';
import { templates } from './catalog';
export function buildSnapshot({ draft, values }: CreationInput) {
    const template = templates.find(item => item.id === values.preset) ?? templates[0];
    const project = createProject();
    project.title = template.name;
    project.actorId = template.actorId;
    project.script = draft;
    project.ratio = values.ratio === '16:9' || values.ratio === '1:1' ? values.ratio : '9:16';
    project.subtitle = { ...project.subtitle, ...subtitleStyles.find(item => item.id === template.style) };
    if (values.speaker) project.speaker = values.speaker;
    if (values.videoModelId) project.videoModelId = values.videoModelId;
    return { project: restoreProject(project), fromChat: true };
}
