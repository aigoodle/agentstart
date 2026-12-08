import { useEffect, useRef, useState } from "react";
import {
    Avatar,
    Button,
    Divider,
    Input,
    Menu,
    Modal,
    Popover,
    Radio,
    Tag,
    message,
} from "antd";
import {
    ArrowRightOutlined,
    BulbOutlined,
    UpOutlined,
    CrownOutlined,
    ExportOutlined,
    LogoutOutlined,
    MessageOutlined,
    SafetyCertificateOutlined,
    SettingOutlined,
    UserOutlined,
} from "@ant-design/icons";
import AppearanceSettings from "./AppearanceSettings";
import { useHostContext } from "@agentstart/client/useHostBridge";
import { isEmbedded, notifyHost } from "@agentstart/client/host-bridge";
import {
    readHostSession,
    SESSION_STORAGE_KEY,
} from "@agentstart/client/host-session-storage";

type Panel = "subscription" | "memory" | "feedback" | "logout" | null;
const memoryKey = "agentstart.workbench.memory.v1";
const feedbackKey = "agentstart.workbench.feedback.v1";
function readLocal(key: string) {
    try {
        return localStorage.getItem(key) || "";
    } catch {
        return "";
    }
}
function exportFeedback(kind: string, text: string) {
    const url = URL.createObjectURL(
        new Blob([`# AgentStart 意见反馈\n\n类型：${kind}\n\n${text}\n`], {
            type: "text/markdown;charset=utf-8",
        }),
    );
    const link = document.createElement("a");
    link.href = url;
    link.download = "AgentStart-意见反馈.md";
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}
export default function AccountMenu({
    onOverlayChange,
}: {
    onOverlayChange: (open: boolean) => void;
}) {
    const context = useHostContext();
    const session = readHostSession();
    const name =
        context?.user?.realName ||
        context?.user?.username ||
        session?.nickName ||
        "我的账户";
    const identity =
        context?.user?.username || session?.app_name || "个人工作空间";
    const connected = !!(context?.token || session?.token);
    const [open, setOpen] = useState(false);
    const [settingsOpen, setSettingsOpen] = useState(false);
    const [panel, setPanel] = useState<Panel>(null);
    const [memory, setMemory] = useState(() => readLocal(memoryKey));
    const [savedMemory, setSavedMemory] = useState(memory);
    const [feedback, setFeedback] = useState(() => readLocal(feedbackKey));
    const [feedbackKind, setFeedbackKind] = useState("体验建议");
    const [notice, holder] = message.useMessage();
    const trigger = useRef<HTMLButtonElement>(null);
    const card = useRef<HTMLDivElement>(null);
    const overlayCallback = useRef(onOverlayChange);
    useEffect(() => {
        overlayCallback.current = onOverlayChange;
    });
    useEffect(() => {
        overlayCallback.current(open || settingsOpen || !!panel);
        return () => overlayCallback.current(false);
    }, [open, settingsOpen, panel]);
    useEffect(() => {
        if (!open && !settingsOpen && !panel) return;
        const close = (event: KeyboardEvent) => {
            if (event.key === "Escape") {
                setOpen(false);
                setSettingsOpen(false);
                setPanel(null);
                trigger.current?.focus();
            }
        };
        document.addEventListener("keydown", close);
        return () => document.removeEventListener("keydown", close);
    }, [open, settingsOpen, panel]);
    const closePanel = () => {
        setPanel(null);
        requestAnimationFrame(() => trigger.current?.focus());
    };
    const saveMemory = () => {
        try {
            localStorage.setItem(memoryKey, memory.trim());
            setSavedMemory(memory.trim());
            void notice.success("偏好记忆已保存");
            closePanel();
        } catch {
            void notice.error("无法保存，请检查浏览器存储空间。");
        }
    };
    const saveFeedback = () => {
        try {
            localStorage.setItem(feedbackKey, feedback);
            void notice.success("反馈草稿已保存");
        } catch {
            void notice.error("草稿保存失败，请导出反馈。");
        }
    };
    const menuLabel = (title: string, description: string, badge?: string) => (
        <span className="account-menu-label">
            <span>
                <strong>{title}</strong>
                <small>{description}</small>
            </span>
            {badge ? (
                <Tag bordered={false}>{badge}</Tag>
            ) : (
                <ArrowRightOutlined className="account-menu-arrow" />
            )}
        </span>
    );
    const content = (
        <div className="account-card" ref={card}>
            <div className="account-card-header">
                <span className="account-avatar-wrap">
                    <Avatar
                        size={43}
                        src={context?.user?.avatar || undefined}
                        icon={!connected ? <UserOutlined /> : undefined}
                    >
                        {connected ? name.slice(0, 1) : undefined}
                    </Avatar>
                    <i />
                </span>
                <div className="account-identity">
                    <strong>{name}</strong>
                    <span>{identity}</span>
                </div>
                <span className="account-header-spark">✧</span>
            </div>
            <div className="account-space-label">
                <SafetyCertificateOutlined />
                <span>我的专属工作空间</span>
                <Tag bordered={false}>{connected ? "已连接" : "本地"}</Tag>
            </div>
            <Divider />
            <Menu
                selectable={false}
                aria-label="账户与工作台菜单"
                onClick={({ key }) => {
                    setOpen(false);
                    if (key === "settings") setSettingsOpen(true);
                    else {
                        if (key === "memory") setMemory(savedMemory);
                        setPanel(key as Panel);
                    }
                }}
                items={[
                    {
                        key: "subscription",
                        icon: <CrownOutlined />,
                        label: menuLabel(
                            "订阅计划",
                            "查看权益与管理订阅",
                            "账户",
                        ),
                    },
                    {
                        key: "memory",
                        icon: <BulbOutlined />,
                        label: menuLabel(
                            "记忆与进化",
                            "留住偏好，让协作更默契",
                        ),
                    },
                    {
                        key: "settings",
                        icon: <SettingOutlined />,
                        label: menuLabel("设置", "外观、主题与工作台偏好"),
                    },
                    {
                        key: "feedback",
                        icon: <MessageOutlined />,
                        label: menuLabel("意见反馈", "一起打磨更好的工作空间"),
                    },
                    { type: "divider" },
                    {
                        key: "logout",
                        danger: true,
                        icon: <LogoutOutlined />,
                        label: (
                            <span className="account-menu-label">
                                <strong>退出登录</strong>
                                <ExportOutlined className="account-menu-arrow" />
                            </span>
                        ),
                    },
                ]}
            />
            <div className="account-card-footer">
                <span className="account-footer-dot" />
                与你一起，让想法发生。
            </div>
        </div>
    );
    return (
        <>
            {holder}
            <Popover
                trigger="click"
                open={open}
                onOpenChange={setOpen}
                content={content}
                placement="topLeft"
                arrow
                rootClassName="account-popover"
                autoAdjustOverflow
                afterOpenChange={(visible) => {
                    if (visible)
                        requestAnimationFrame(() =>
                            card.current
                                ?.querySelector<HTMLElement>(
                                    '[role="menuitem"]',
                                )
                                ?.focus(),
                        );
                }}
            >
                <button
                    ref={trigger}
                    className={`workspace-account-trigger ${open ? "is-open" : ""}`}
                    aria-label="打开账户菜单"
                    aria-expanded={open}
                    aria-haspopup="menu"
                >
                    <Avatar
                        size={29}
                        src={context?.user?.avatar || undefined}
                        icon={!connected ? <UserOutlined /> : undefined}
                    >
                        {connected ? name.slice(0, 1) : undefined}
                    </Avatar>
                    <span className="account-trigger-copy">
                        <strong>{connected ? name : "我的工作空间"}</strong>
                        <small>账户与偏好</small>
                    </span>
                    <UpOutlined className="account-trigger-chevron" />
                </button>
            </Popover>
            <AppearanceSettings
                open={settingsOpen}
                onClose={() => {
                    setSettingsOpen(false);
                    requestAnimationFrame(() => trigger.current?.focus());
                }}
            />
            <Modal
                rootClassName="account-detail-modal"
                title="订阅计划"
                open={panel === "subscription"}
                onCancel={closePanel}
                footer={<Button onClick={closePanel}>知道了</Button>}
            >
                <div className="account-plan-banner">
                    <CrownOutlined />
                    <span>让每一份灵感，走得更远。</span>
                    <p>为你的工作方式，找到合适的能力与权益。</p>
                </div>
                <div className="account-plan-status">
                    <span>当前订阅</span>
                    <Tag>尚未同步</Tag>
                </div>
                <p className="account-detail-note">
                    这里将显示你的套餐、用量与续订信息。当前工作台尚未接入订阅服务，不会发起扣款。
                </p>
                <Button
                    block
                    type="primary"
                    disabled={!isEmbedded}
                    onClick={() => {
                        notifyHost("account:open-subscription");
                        void notice.info("已请求所属平台打开订阅管理");
                        closePanel();
                    }}
                >
                    前往订阅管理 <ArrowRightOutlined />
                </Button>
                {!isEmbedded && (
                    <p className="account-detail-caption">
                        请在所属平台中管理你的订阅。
                    </p>
                )}
            </Modal>
            <Modal
                rootClassName="account-detail-modal"
                title="记忆与进化"
                open={panel === "memory"}
                onCancel={closePanel}
                okText="保存记忆"
                cancelText="取消"
                onOk={saveMemory}
            >
                <div className="account-detail-intro">
                    <span>
                        <BulbOutlined />
                    </span>
                    <div>
                        <strong>把你的工作习惯，留在这里。</strong>
                        <p>记录称呼、表达风格与常用的工作背景。</p>
                    </div>
                </div>
                <label className="account-field-label">
                    个人偏好
                    <Input.TextArea
                        rows={6}
                        maxLength={3000}
                        showCount
                        placeholder="例如：称呼我为小陈；方案先给结论，再说明依据；我主要负责产品设计。"
                        value={memory}
                        onChange={(event) => setMemory(event.target.value)}
                    />
                </label>
                <p className="account-detail-note">
                    这份手动记忆保存在当前浏览器，供你随时查阅；尚不会自动加入智能体对话。
                </p>
            </Modal>
            <Modal
                rootClassName="account-detail-modal"
                title="意见反馈"
                open={panel === "feedback"}
                onCancel={closePanel}
                footer={
                    <>
                        <Button onClick={saveFeedback}>保存草稿</Button>
                        <Button
                            type="primary"
                            icon={<ExportOutlined />}
                            disabled={!feedback.trim()}
                            onClick={() =>
                                exportFeedback(feedbackKind, feedback.trim())
                            }
                        >
                            导出反馈
                        </Button>
                    </>
                }
            >
                <div className="account-detail-intro">
                    <span>
                        <MessageOutlined />
                    </span>
                    <div>
                        <strong>你的每个建议，我们都想听见。</strong>
                        <p>哪里不顺手，或者还希望我们做些什么？</p>
                    </div>
                </div>
                <Radio.Group
                    aria-label="反馈类型"
                    optionType="button"
                    buttonStyle="solid"
                    value={feedbackKind}
                    onChange={(event) => setFeedbackKind(event.target.value)}
                    options={["体验建议", "功能需求", "问题反馈"]}
                />
                <label className="account-field-label">
                    反馈内容
                    <Input.TextArea
                        rows={5}
                        maxLength={3000}
                        showCount
                        value={feedback}
                        placeholder="描述你的想法，或遇到问题时的操作步骤…"
                        onChange={(event) => setFeedback(event.target.value)}
                    />
                </label>
                <p className="account-detail-caption">
                    反馈服务接入前，可先保存草稿或导出后交给管理员。
                </p>
            </Modal>
            <Modal
                rootClassName="account-detail-modal"
                title="退出登录"
                open={panel === "logout"}
                onCancel={closePanel}
                okText={isEmbedded ? "请求退出" : "退出登录"}
                cancelText="取消"
                okButtonProps={{ danger: true }}
                onOk={() => {
                    if (isEmbedded) {
                        notifyHost("account:logout");
                        closePanel();
                        void notice.info("已向所属平台发送退出请求");
                    } else {
                        try {
                            localStorage.removeItem(SESSION_STORAGE_KEY);
                        } catch {
                            void notice.error(
                                "无法清除当前登录信息，请检查浏览器设置。",
                            );
                            return;
                        }
                        window.location.reload();
                    }
                }}
            >
                <p className="account-logout-copy">
                    {isEmbedded
                        ? "将请求所属平台退出当前账号，登录状态由所属平台确认。"
                        : "将清除当前浏览器中的登录凭据。项目、偏好和保存的成果会保留。"}
                </p>
            </Modal>
        </>
    );
}
