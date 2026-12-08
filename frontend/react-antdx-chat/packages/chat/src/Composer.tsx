import SkillPicker from './SkillPicker';
import { useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import { buildSkillInputs } from '@agentstart/sdk/agent-skills';
import { useEffect } from 'react';
import type { ReactNode } from 'react';
import { CloseOutlined, OpenAIOutlined, ThunderboltOutlined } from '@ant-design/icons';
import ConversationInput from './ConversationInput';
import AgentApprovalCard from '@agentstart/ui/AgentApprovalCard';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useAgentSession } from './session';

export function TaskInput({ inline = false, extraFooter }: { inline?: boolean; extraFooter?: ReactNode }) {
    const skills = useAgentSkills();
    const { selectedSkillIds, setSelectedSkillIds, senderRef, listRef, curConversation, draft, setDraft, isRequesting, sendMessage, abort,
        resolveConversationId, deepThink, setDeepThink, pendingApproval, approvalResolving, decideApproval } = useAgentSession();
    const { location, navigate } = useWorkspaceNavigation();
    useEffect(() => {
        if (location.path === '/chat' || location.path === '/conversation') senderRef.current?.focus({ cursor: 'end' });
    }, [location.path, curConversation, senderRef]);
    const selectedSkills = skills.filter(skill => selectedSkillIds.includes(skill.key));
    return <div className={inline ? 'task-start-input' : 'conversation-composer'}>
        <AgentApprovalCard approval={pendingApproval} loading={approvalResolving} onDecision={decision => void decideApproval(decision)} />
        <ConversationInput
            senderRef={senderRef}
            key={curConversation}
            value={draft}
            onChange={setDraft}
            loading={isRequesting}
            onSubmit={value => {
                if (sendMessage(value, buildSkillInputs(skills, selectedSkillIds))) {
                    navigate('conversation', { task: resolveConversationId(curConversation) });
                    setDraft('');
                    listRef.current?.scrollTo({ top: 'bottom' });
                    senderRef.current?.clear?.();
                }
            }}
            onCancel={() => abort()}
            placeholder="描述你的目标，交给智能体一起完成…"
            context={(inline || selectedSkills.length > 0) && <div className="agent-selected-skills" role="list" aria-label="已选技能" aria-live="polite">
                {selectedSkills.map(skill => <span className="agent-selected-skill" role="listitem" key={skill.key} title={skill.description}>
                    <ThunderboltOutlined /><span>{skill.title}</span><button type="button" aria-label={`移除技能：${skill.title}`} onClick={() => setSelectedSkillIds(selectedSkillIds.filter(id => id !== skill.key))}><CloseOutlined /></button>
                </span>)}
            </div>}
            toolbar={<>
                <button type="button" className="agent-thinking-trigger" aria-pressed={deepThink} onClick={() => setDeepThink(!deepThink)}><OpenAIOutlined /><span>深度思考</span><i aria-hidden="true" /></button>
                <SkillPicker />
                {extraFooter}
            </>}
            autoSize={{ minRows: inline ? 3 : 2, maxRows: inline ? 3 : 8 }}
        />
    </div>;
}
