import type React from "react";
import { SyncOutlined } from "@ant-design/icons";
import { Actions } from "@ant-design/x";
import locale from "@agentstart/sdk/locale";
import { useAgentSession } from "./session";

interface FooterProps {
    id?: string | number;
    content: string;
    status?: string;
}

const BubbleFooter: React.FC<FooterProps> = ({ id, content, status }) => {
    const context = useAgentSession();
    const items = [
        {
            key: "retry",
            label: locale.retry,
            icon: <SyncOutlined />,
            onItemClick: () => {
                if (id != null) {
                    context.onReload?.(id, {});
                }
            },
        },
        {
            key: "copy",
            actionRender: <Actions.Copy text={content} />,
        },
    ];
    if (status === "updating" || status === "loading") return null;
    return (
        <div className="flex">{id != null && <Actions items={items} />}</div>
    );
};

export default BubbleFooter;
