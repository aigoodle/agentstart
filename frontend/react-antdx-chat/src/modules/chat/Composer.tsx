import { useEffect } from "react";
import { OpenAIOutlined } from "@ant-design/icons";
import { Sender } from "@ant-design/x";
import { Flex } from "antd";
import AgentApprovalCard from "../../components/AgentApprovalCard";
import locale from "../../_utils/locale";
import { CHAT_LABEL } from "../../lib/provider";
import { useWorkspaceNavigation } from "../../platform/navigation";
import { useAgentSession } from "./session";

export default function ChatComposer() {
    const { senderRef, listRef, curConversation, draft, setDraft, isRequesting, sendMessage, abort,
        deepThink, setDeepThink, pendingApproval, approvalResolving, decideApproval } = useAgentSession();
    const { location, navigate } = useWorkspaceNavigation();
    const setSection = navigate;
    useEffect(() => {
        if (location.path === "/chat") senderRef.current?.focus({ cursor: "end" });
    }, [location.path, curConversation, senderRef]);
    return (
                            <div className="workbench-composer shrink-0 border-t border-slate-100 bg-white/80 px-4 py-3 backdrop-blur dark:border-zinc-800 dark:bg-[#141414]/80">
                                <AgentApprovalCard
                                    approval={pendingApproval}
                                    loading={approvalResolving}
                                    onDecision={(decision) =>
                                        void decideApproval(decision)
                                    }
                                />
                                <Sender
                                    suffix={false}
                                    ref={senderRef}
                                    key={curConversation}
                                    value={draft}
                                    onChange={(value) => setDraft(value)}
                                    loading={isRequesting}
                                    onSubmit={(val) => {
                                        if (sendMessage(val)) {
                                            setSection("chat");
                                            setDraft("");
                                            listRef.current?.scrollTo({
                                                top: "bottom",
                                            });
                                            senderRef.current?.clear?.();
                                        }
                                    }}
                                    onCancel={() => abort()}
                                    placeholder="描述你的目标，交给智能体一起完成…"
                                    footer={(actionNode) => (
                                        <Flex
                                            justify="space-between"
                                            align="center"
                                        >
                                            <Flex gap="small" align="center">
                                                <Sender.Switch
                                                    value={deepThink}
                                                    onChange={(checked) =>
                                                        setDeepThink(checked)
                                                    }
                                                    icon={<OpenAIOutlined />}
                                                >
                                                    {locale.deepThink}
                                                </Sender.Switch>
                                            </Flex>
                                            <Flex align="center">
                                                {actionNode}
                                            </Flex>
                                        </Flex>
                                    )}
                                    autoSize={{ minRows: 2, maxRows: 6 }}
                                    className="mx-auto w-full max-w-[940px]"
                                />
                                <div className="mx-auto mt-2 max-w-[940px] text-center text-xs text-slate-400 dark:text-zinc-500">
                                    内容由 AI 生成, 仅供参考, 请甄别后使用 · 由{" "}
                                    {CHAT_LABEL} 提供能力
                                </div>
                            </div>
    );
}
