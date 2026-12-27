import HumanInput from './HumanInput';
import { ARTIFACT_MEDIA_COMPONENTS, artifactMessageMarkdown, ProgressLine } from '@agentstart/ui/ArtifactMedia';
import CreationTasks from './CreationTasks';
import type { ThreadMessage } from './ConversationPanel';
import { UserOutlined } from "@ant-design/icons";
import type { BubbleListProps } from "@ant-design/x";
import XMarkdown from "@ant-design/x-markdown";
import "./messages.css";
import BubbleFooter from "./BubbleFooter";

const messageComponents = {
    ...ARTIFACT_MEDIA_COMPONENTS,
    'human-input': HumanInput,
    table: ({ children }: { children?: React.ReactNode }) =>
        <div className="message-table"><table>{children}</table></div>,
} as unknown as React.ComponentProps<typeof XMarkdown>['components'];

const AssistantAvatar = (
    <span className="message-avatar is-agent" role="img" aria-label="AgentStart">
        <svg viewBox="0 0 36 36" width="23" height="23" fill="currentColor" aria-hidden="true">
            <path d="M1 31 14 5q4-7 8 0l3 6L14 31Z" opacity=".7" />
            <path d="m14 5 13 26h8L22 5q-4-7-8 0Z" />
            <path d="m20 21 5 10H15Z" opacity=".9" />
        </svg>
    </span>
);

const UserAvatar = <span className="message-avatar is-user" role="img" aria-label="我"><UserOutlined /></span>;

export const getRole = (markdownClass: string, messages: ThreadMessage[], registeredBlocks = false) => ({
    assistant: {
        placement: "start",
        avatar: AssistantAvatar,
        variant: "borderless",
        loadingRender: () => <ProgressLine>正在思考…</ProgressLine>,
        footer: (content, info) => (
            <BubbleFooter
                content={String(content)}
                status={info.status}
                id={info.key}
            />
        ),
        contentRender: (content, info) => {
            const text =
                typeof content === "string" ? content : String(content ?? "");
            const message = messages.find(item => item.key === info.key);
            const streaming = info.status === "updating" || info.status === "loading";
            return (
                <CreationTasks text={text} streaming={streaming} taskCards={message?.taskCards} progress={message?.progress} generatingFile={message?.generatingFile}
                    blocks={message?.blocks} renderBlockMedia={!registeredBlocks}>
                    {body => <XMarkdown
                        components={messageComponents}
                        paragraphTag="div"
                        className={markdownClass}
                        streaming={{
                            hasNextChunk: streaming,
                            enableAnimation: streaming && typeof window !== "undefined"
                                && !window.matchMedia?.("(prefers-reduced-motion: reduce)").matches
                                && document.documentElement.dataset.motion !== "off",
                        }}
                    >
                        {artifactMessageMarkdown(body)}
                    </XMarkdown>}
                </CreationTasks>
            );
        },
    },
    user: { placement: "end", variant: "borderless", avatar: UserAvatar },
} satisfies NonNullable<BubbleListProps["role"]>);
