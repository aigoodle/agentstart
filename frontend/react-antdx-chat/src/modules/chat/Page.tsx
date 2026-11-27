import { Bubble } from "@ant-design/x";
import AiBotIcon from "../../components/AiBotIcon";
import { useWorkspaceServices } from "../../platform/services";
import { useIsDark } from "../../lib/useHostBridge";
import { useAgentSession } from "./session";
import { getRole } from "./bubbles";

export default function ChatPage() {
    const { messages, setDraft, listRef } = useAgentSession();
    const { templates } = useWorkspaceServices();
    const isDark = useIsDark();
    return messages.length === 0 ? (
                                <div className="workspace-chat-welcome">
                                    <div className="chat-welcome-emblem">
                                        <AiBotIcon size={54} />
                                        <span />
                                    </div>
                                    <h1>说说你想完成的事。</h1>
                                    <p>
                                        可以是一个问题，也可以是一项复杂的工作。
                                        <br />
                                        补充目标与背景，我们一起找到下一步。
                                    </p>
                                    <div className="chat-welcome-prompts">
                                        {templates
                                            .filter((_, i) =>
                                                [0, 7, 11].includes(i),
                                            )
                                            .map((t) => (
                                                <button
                                                    key={t.key}
                                                    onClick={() =>
                                                        setDraft(t.description)
                                                    }
                                                >
                                                    {t.icon}
                                                    <span>{t.title}</span>
                                                </button>
                                            ))}
                                    </div>
                                </div>
                            ) : (
                                <div className="pt-4">
                                    <Bubble.List
                                        ref={listRef}
                                        styles={{
                                            root: {
                                                maxWidth: 940,
                                                marginBlockEnd: 24,
                                                marginInline: "auto",
                                            },
                                        }}
                                        items={messages.map((i) => ({
                                            ...i.message,
                                            content:
                                                typeof i.message.content ===
                                                "string"
                                                    ? i.message.content
                                                    : ((
                                                          i.message.content as
                                                              | {
                                                                    text?: string;
                                                                }
                                                              | undefined
                                                      )?.text ?? ""),
                                            key: i.id,
                                            status: i.status,
                                            loading: i.status === "loading",
                                            extraInfo: i.extraInfo,
                                        }))}
                                        role={getRole(
                                            isDark
                                                ? "x-markdown-dark"
                                                : "x-markdown-light",
                                        )}
                                    />
                                </div>
    );
}
