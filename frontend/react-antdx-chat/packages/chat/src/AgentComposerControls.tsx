import { CloseOutlined, OpenAIOutlined, ThunderboltOutlined } from '@ant-design/icons';
import type { ComposerControls } from '@agentstart/sdk/composer';
import { useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import SkillPicker from './SkillPicker';

export interface AgentComposerValues { deepThink: boolean; selectedSkillIds: string[] }
export function AgentToolbar({ values, setValue, disabled }: ComposerControls<AgentComposerValues>) {
    return <>
        <button type="button" disabled={disabled} className="agent-thinking-trigger" aria-pressed={values.deepThink} onClick={() => setValue('deepThink', !values.deepThink)}><OpenAIOutlined /><span>深度思考</span><i aria-hidden="true" /></button>
        <SkillPicker disabled={disabled} selectedSkillIds={values.selectedSkillIds} onChange={ids => setValue('selectedSkillIds', ids)} />
    </>;
}
export function AgentContext({ values, setValue, disabled }: ComposerControls<AgentComposerValues>) {
    const skills = useAgentSkills();
    const selected = skills.filter(skill => values.selectedSkillIds.includes(skill.key));
    return <div className="agent-selected-skills" role="list" aria-label="已选技能" aria-live="polite">
        {selected.map(skill => <span className="agent-selected-skill" role="listitem" key={skill.key} title={skill.description}>
            <ThunderboltOutlined /><span>{skill.title}</span><button type="button" disabled={disabled} aria-label={`移除技能：${skill.title}`} onClick={() => setValue('selectedSkillIds', values.selectedSkillIds.filter(id => id !== skill.key))}><CloseOutlined /></button>
        </span>)}
    </div>;
}
