import { EditOutlined, PictureOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { useId } from 'react';
import { useAgentSession } from './session';

const starters = [
    { label: '写文案', icon: EditOutlined, prompt: '请帮我写一篇新品发布文案，面向第一次了解产品的用户。产品是' },
    { label: '设计海报', icon: PictureOutlined, prompt: '请帮我设计一张竖版活动海报，画面简洁，留出标题位置。活动主题是' },
    { label: '构思脚本', icon: VideoCameraOutlined, prompt: '请帮我构思一个 30 秒的短视频脚本，按镜头列出画面、旁白和时长。主题是' },
];

export default function ConversationWelcome({ showStarters }: { showStarters: boolean }) {
    const { draft, setDraft, senderRef } = useAgentSession();
    const id = useId();
    const hasCustomDraft = draft.trim() && !starters.some(item => item.prompt === draft);
    const insert = (prompt: string) => {
        setDraft(prompt);
        requestAnimationFrame(() => senderRef.current?.focus({ cursor: 'end' }));
    };

    return <div className="conversation-empty">
        <svg className="conversation-flight" viewBox="0 0 260 120" fill="none" aria-hidden="true">
            <defs>
                <linearGradient id={id} x1="0" y1="1" x2=".8" y2="0">
                    <stop stopColor="var(--wb-primary)" />
                    <stop offset="1" stopColor="currentColor" />
                </linearGradient>
            </defs>
            <path d="M9 77C34 110 96 101 85 76C76 56 44 97 91 104Q121 109 138 75"
                stroke="currentColor" strokeOpacity=".65" strokeWidth="1.6" strokeDasharray="3 6" strokeLinecap="round" />
            <path d="m84 47 103-33-34 80-23-24-18 13-3-25Z" fill="var(--wb-primary)" />
            <path d="m84 47 103-33-78 44Z" fill="currentColor" />
            <path d="m109 58 78-44-67 51-8 18Z" fill="var(--wb-primary)" />
            <path d="m112 83 8-18 14 3Z" fill="var(--ws-text)" opacity=".45" />
            <path d="m120 65 67-51-34 80Z" fill={`url(#${id})`} />
            <path d="m120 65 67-51-65 53Z" fill="white" opacity=".65" />
            <path d="M70 13q1 10 10 11-9 1-10 11-1-10-10-11 9-1 10-11Zm130 43q1 8 8 9-7 1-8 9-1-8-8-9 7-1 8-9Z" fill="currentColor" />
            <circle cx="116" cy="15" r="2.5" fill="currentColor" opacity=".6" />
            <circle cx="226" cy="36" r="3" fill="var(--wb-primary)" />
        </svg>
        <h2>今天想创作什么？</h2>
        <p>从一句话或一张图片开始，和 Agent 一起完善想法。</p>
        {showStarters && <div className="conversation-starters" aria-hidden={!!hasCustomDraft} role="group" aria-label="插入开场示例">
            {starters.map(({ label, icon: Icon, prompt }) =>
                <button key={label} type="button" title={prompt + '…'} onClick={() => insert(prompt)}>
                    <Icon />{label}
                </button>)}
        </div>}
    </div>;
}
