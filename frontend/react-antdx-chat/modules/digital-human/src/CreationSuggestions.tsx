import type { CreationSlotProps } from '@agentstart/sdk/creation';
import { templates } from './catalog';
export default function CreationSuggestions({ setDraft, setValue }: CreationSlotProps) {
    return <><span>从模板开始</span>{templates.slice(0, 4).map(template => <button key={template.id} type="button" onClick={() => { setValue('preset', template.id); setDraft(template.script); }}>{template.name}</button>)}</>;
}
