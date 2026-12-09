import { AgentToolbar, AgentContext } from './AgentComposerControls';
import { useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import { buildSkillInputs } from '@agentstart/sdk/agent-skills';
import { useEffect } from 'react';
import type { ReactNode } from 'react';
import BusinessComposer from './BusinessComposer';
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
    return <div className={inline ? 'task-start-input' : 'conversation-composer'}>
        <AgentApprovalCard approval={pendingApproval} loading={approvalResolving} onDecision={decision => void decideApproval(decision)} />
        <BusinessComposer
            senderRef={senderRef}
            key={curConversation}
            draft={draft}
            onDraftChange={setDraft}
            values={{ deepThink, selectedSkillIds }}
            onValuesChange={values => { setDeepThink(values.deepThink); setSelectedSkillIds(values.selectedSkillIds); }}
            loading={isRequesting}
            extension={{ id: 'agent', Toolbar: AgentToolbar, Context: AgentContext, placeholder: '描述你的目标，交给智能体一起完成…', buildData: values => ({ parameters: { deep_think: values.deepThink }, skills: skills.filter(skill => values.selectedSkillIds.includes(skill.key)).map(skill => ({ id: skill.key, label: skill.title, moduleId: skill.moduleId, parameters: { instructions: skill.instructions, input_hint: skill.inputHint } })) }), describe: values => [{ label: '深度思考', value: values.deepThink ? '开启' : '关闭', kind: 'mode' }, ...skills.filter(skill => values.selectedSkillIds.includes(skill.key)).map(skill => ({ label: '技能', value: skill.title, kind: 'skill' as const }))], submit: (value, values, submission) => {
                const accepted = sendMessage(value, { ...buildSkillInputs(skills, values.selectedSkillIds), deep_think: values.deepThink }, submission);
                if (accepted) {
                    navigate('conversation', { task: resolveConversationId(curConversation) });
                    listRef.current?.scrollTo({ top: 'bottom' });
                }
                return accepted;
            } }}
            onCancel={() => abort()}
            toolbar={extraFooter}
            autoSize={{ minRows: inline ? 3 : 2, maxRows: inline ? 3 : 8 }}
        />
    </div>;
}
