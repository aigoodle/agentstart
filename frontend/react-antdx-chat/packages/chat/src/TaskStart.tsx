import { Button } from 'antd';
import type { GetRef } from 'antd';
import { Sender } from '@ant-design/x';
import BusinessComposer from './BusinessComposer';
import { CHAT_LABEL } from '@agentstart/client/provider';
import { useConversations } from '@agentstart/sdk/conversations';
import { submitConversation } from '@agentstart/sdk/conversation-execution';
import { Component, Suspense, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { RobotOutlined } from '@ant-design/icons';
import { useHomeCatalog } from '@agentstart/sdk/home';
import { useCreationModes } from '@agentstart/sdk/creation';
import type { CreationInput, CreationSlotProps } from '@agentstart/sdk/creation';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import InspirationGallery from '@agentstart/ui/InspirationGallery';
import { useAgentSession } from './session';
import { TaskInput } from './Composer';
import './task-start.css';

class SlotBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
    state = { failed: false };
    static getDerivedStateFromError() { return { failed: true }; }
    render() { return this.state.failed ? <span role="alert">选项加载失败，请刷新重试</span> : this.props.children; }
}

export default function TaskStart() {
    const modes = useCreationModes();
    const extensions = useConversations();
    const catalog = useHomeCatalog();
    const { navigate } = useWorkspaceNavigation();
    const { setDraft, senderRef } = useAgentSession();
    const [selected, setSelected] = useState('agent');
    const [inputs, setInputs] = useState<Record<string, CreationInput>>({});
    const refs = useRef<Array<HTMLButtonElement | null>>([]);
    const inputRef = useRef<GetRef<typeof Sender>>(null);
    const id = useId();
    const mode = modes.find(item => item.id === selected);
    const active = mode?.id ?? 'agent';
    const tabs = [{ id: 'agent', label: 'Agent 模式', icon: <RobotOutlined /> }, ...modes];
    const input = inputs[active] ?? { draft: '', values: { ...mode?.defaults } };
    const patch = (changes: Partial<CreationInput>) => setInputs(previous => ({ ...previous, [active]: { ...(previous[active] ?? input), ...changes } }));
    const props: CreationSlotProps = { ...input, setDraft: draft => patch({ draft }), onChange: values => patch({ values }), setValue: (key, value) => patch({ values: { ...input.values, [key]: value } }), disabled: false };
    const fill = (prompt: string) => {
        if (mode) { props.setDraft(prompt); inputRef.current?.focus(); }
        else { setDraft(prompt); senderRef.current?.focus({ cursor: 'end' }); }
    };
    const starters = catalog.starters.slice(0, 6);
    return <div className="task-start">
        <header className="creation-heading"><h1>{mode?.title ?? <>把想法交给 <span className="creation-title-accent">Agent</span>，一起完成下一步</>}</h1><p>描述目标，选择适合的创作方式。</p></header>
        <section className={`creation-compose creation-tone-${mode?.tone ?? 'blue'}`} aria-label="新建任务">
            <div className="creation-tabs" role="tablist" aria-label="创作类型">
                {tabs.map((tab, index) => <button key={tab.id} ref={node => { refs.current[index] = node; }} role="tab" id={`${id}-tab-${tab.id}`} aria-controls={`${id}-panel`} aria-selected={active === tab.id} tabIndex={active === tab.id ? 0 : -1}
                    onClick={() => { setSelected(tab.id); }} onKeyDown={event => {
                        const next = event.key === 'ArrowRight' ? (index + 1) % tabs.length : event.key === 'ArrowLeft' ? (index - 1 + tabs.length) % tabs.length : event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : -1;
                        if (next < 0) return;
                        event.preventDefault(); setSelected(tabs[next].id); refs.current[next]?.focus();
                    }}>{tab.icon}<span>{tab.label}</span></button>)}
            </div>
            <div id={`${id}-panel`} role="tabpanel" aria-labelledby={`${id}-tab-${active}`} className="creation-panel">
                {mode ? <div className="task-start-input">
                    <BusinessComposer key={active} senderRef={inputRef} draft={input.draft} onDraftChange={props.setDraft}
                        values={input.values} onValuesChange={props.onChange} clearOnSubmit={false} autoSize={{ minRows: 3, maxRows: 3 }}
                        context={<div className="creation-context-space" aria-hidden="true" />}
                        extension={{ id: active, placeholder: mode.placeholder, describe: mode.describe, Toolbar: mode.Toolbar,
                            submit: async (draft, values, submission) => {
                                const next = { draft: draft.trim(), values };
                                if (mode.conversation) {
                                    const extension = extensions.find(item => item.id === mode.conversation?.id && item.pageIds.includes(mode.pageId));
                                    if (!extension) throw new Error('创作组件未安装');
                                    const snapshot = await mode.conversation.buildSnapshot(next);
                                    const record = submitConversation(extension, { pageId: mode.pageId, title: `${mode.label} · ${next.draft.slice(0, 24)}`, input: next.draft, data: submission, snapshot, initial: true });
                                    navigate('conversation', { record });
                                } else navigate(mode.pageId, mode.buildSearch(next));
                            },
                        }}
                        toolbar={({ disabled }) => <Button className="creation-editor-link" type="text" disabled={disabled} onClick={() => navigate(mode.pageId, mode.buildSearch(input))}>完整编辑器</Button>} />
                </div> : <TaskInput inline />}
            </div>
        </section>
        <p className="creation-disclaimer">内容由 AI 生成，仅供参考，请甄别后使用 · 由 {CHAT_LABEL} 提供能力</p>
        <div className="creation-suggestions">{mode?.Suggestions ? <SlotBoundary key={active}><Suspense fallback={null}><mode.Suggestions {...props} /></Suspense></SlotBoundary> : <><span>试试这些</span>{starters.slice(0, 4).map(item => <button key={item.id} onClick={() => fill(item.prompt)}>{item.title}</button>)}</>}</div>
        <InspirationGallery />
    </div>;
}
