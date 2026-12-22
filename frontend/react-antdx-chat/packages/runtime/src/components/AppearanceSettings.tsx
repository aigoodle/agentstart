import { Modal, Segmented, Switch } from "antd";
import {
    SettingOutlined,
    SunOutlined,
    MoonOutlined,
    DesktopOutlined,
} from "@ant-design/icons";
import { accentColors, setAppearance, useAppearance } from "@agentstart/client/appearance";

export default function AppearanceSettings({
    open,
    onClose,
}: {
    open: boolean;
    onClose: () => void;
}) {
    const settings = useAppearance();
    return (
        <>
            <Modal
                title="工作台设置"
                open={open}
                onCancel={onClose}
                centered
                width={540}
                footer={null}
                rootClassName="appearance-modal"
                // 恢复设置弹窗的切角与流光时，同步启用下方的「面板风格」。
                // classNames={{ container: "hud-panel" }}
                styles={{ body: { maxHeight: "calc(100dvh - 160px)", overflowY: "auto" } }}
            >
                <div className="settings-intro">
                    <span className="settings-orb">
                        <SettingOutlined />
                    </span>
                    <div>
                        <strong>打造你的专属空间</strong>
                        <p>主题实时生效，偏好自动保存</p>
                    </div>
                </div>
                <section className="settings-section">
                    <h3>颜色模式</h3>
                    <Segmented
                        block
                        value={settings.mode}
                        onChange={(mode) =>
                            setAppearance({
                                mode: mode as "auto" | "light" | "dark",
                            })
                        }
                        options={[
                            {
                                value: "light",
                                label: "明亮",
                                icon: <SunOutlined />,
                            },
                            {
                                value: "dark",
                                label: "暗黑",
                                icon: <MoonOutlined />,
                            },
                            {
                                value: "auto",
                                label: "自动",
                                icon: <DesktopOutlined />,
                            },
                        ]}
                    />
                    <p>自动模式跟随宿主；独立打开时使用暗黑模式。</p>
                </section>
                {/* 暂时没有使用 hud-panel 的工作台面板，保留原有风格选项以便恢复。 */}
                {/*
                <section className="settings-section">
                    <h3>面板风格</h3>
                    <div className="style-options">
                        {(["tech", "simple"] as const).map((visual) => (
                            <button
                                key={visual}
                                className={`style-option ${settings.visual === visual ? "selected" : ""}`}
                                aria-pressed={settings.visual === visual}
                                onClick={() => setAppearance({ visual })}
                            >
                                <span className={`style-preview ${visual}`}>
                                    <i />
                                    <i />
                                    <i />
                                </span>
                                <strong>
                                    {visual === "tech"
                                        ? "科技切角"
                                        : "简约圆角"}
                                </strong>
                            </button>
                        ))}
                    </div>
                </section>
                */}
                <section className="settings-section">
                    <h3>主题色</h3>
                    <div className="accent-options">
                        {(
                            Object.keys(accentColors) as Array<
                                keyof typeof accentColors
                            >
                        ).map((accent) => (
                            <button
                                key={accent}
                                aria-pressed={settings.accent === accent}
                                className={
                                    settings.accent === accent ? "selected" : ""
                                }
                                onClick={() => setAppearance({ accent })}
                            >
                                <i
                                    style={{ background: accentColors[accent] }}
                                />
                                {
                                    {
                                        cyan: "量子青",
                                        violet: "星云紫",
                                        blue: "极光蓝",
                                    }[accent]
                                }
                            </button>
                        ))}
                    </div>
                </section>
                <section className="settings-section settings-row">
                    <div>
                        <h3>界面动效</h3>
                        <p>控制弹窗、侧栏等界面的过渡动画</p>
                    </div>
                    <Switch
                        aria-label="界面动效"
                        checked={settings.motion}
                        onChange={(motion) => setAppearance({ motion })}
                    />
                </section>
                <div className="settings-note">你的灵感，你的节奏。</div>
            </Modal>
        </>
    );
}
