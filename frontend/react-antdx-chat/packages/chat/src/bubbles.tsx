import { ArtifactMarkdownImage, ArtifactMarkdownLink, ArtifactVideo } from '@agentstart/ui/ArtifactMedia';
import { UserOutlined } from "@ant-design/icons";
import type { BubbleListProps } from "@ant-design/x";
import XMarkdown from "@ant-design/x-markdown";
import { Avatar } from "antd";
import AiBotIcon from "@agentstart/ui/AiBotIcon";
import BubbleFooter from "./BubbleFooter";

const AssistantAvatar = (
    <Avatar
        size={36}
        style={{
            background: "#ffffff",
            color: "#fff",
            boxShadow: "0 4px 12px rgba(139, 92, 246, 0.18)",
        }}
        icon={<AiBotIcon size={28} />}
    />
);

const UserAvatar = (
    <Avatar
        size={36}
        style={{
            background: "linear-gradient(135deg, #64748b 0%, #334155 100%)",
            color: "#fff",
        }}
        icon={<UserOutlined />}
    />
);

export const getRole = (markdownClass: string) => ({
    assistant: {
        placement: "start",
        avatar: AssistantAvatar,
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
            const normalized = text.replace(/\n\n/g, "<br/><br/>");
            return (
                <XMarkdown
                    components={{img: ArtifactMarkdownImage, a: ArtifactMarkdownLink, video: ArtifactVideo} as unknown as React.ComponentProps<typeof XMarkdown>['components']}
                    paragraphTag="div"
                    className={markdownClass}
                    streaming={{
                        hasNextChunk:
                            info.status === "updating" ||
                            info.status === "loading",
                        enableAnimation: true,
                    }}
                >
                    {normalized}
                </XMarkdown>
            );
        },
    },
    user: { placement: "end", avatar: UserAvatar },
} satisfies NonNullable<BubbleListProps["role"]>);
