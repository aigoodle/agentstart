import '@agentstart/ui/style.css';
import '@agentstart/runtime/style.css';
import '@agentstart/chat/style.css';
/* eslint-disable react-refresh/only-export-components */
import { StrictMode, useLayoutEffect } from "react";
import { createRoot } from "react-dom/client";
import { ConfigProvider, theme as antdTheme } from "antd";
import { accentColors, useAppearance } from "@agentstart/client/appearance";
// XMarkdown 浅/深色主题样式同时载入，由内容包裹层的 className 选择生效（见 App / Copilot）。
import "@ant-design/x-markdown/themes/light.css";
import "@ant-design/x-markdown/themes/dark.css";
import { Workbench } from "@agentstart/runtime";
import modules from "virtual:workspace-modules";
import { Copilot } from "@agentstart/chat/components";
import { initHostBridge, isHostManaged } from "@agentstart/client/host-bridge";
import { useHostContext, useIsDark } from "@agentstart/client/useHostBridge";

// 作为宿主 iframe 嵌入时，初始化通讯桥（发送 chat:ready 并接收 host:context）。
initHostBridge();

// 布局模式：URL 带 ?mode=Copilot 时渲染助手式（Copilot 侧边面板）界面，否则全屏聊天。
// 仅在入口读取一次（无需路由），两种界面共用同一套 Chat 对接逻辑（useChat）。
const isCopilotMode =
    new URLSearchParams(window.location.search).get("mode")?.toLowerCase() ===
    "copilot";

// 解析工作台外观偏好及宿主主题；Copilot 保留宿主主题。
// 同时把 dark 类同步到 <html>，让 Tailwind 的 dark: 变体随之生效。
function Root() {
    const isDark = useIsDark();
    const appearance = useAppearance();
    const hostContext = useHostContext();

    useLayoutEffect(() => {
        const root = document.documentElement;
        root.dataset.visual = isCopilotMode ? "simple" : appearance.visual;
        root.dataset.motion = appearance.motion ? "on" : "off";
        root.style.setProperty("--wb-accent", accentColors[appearance.accent]);
        root.style.colorScheme = isDark ? "dark" : "light";
        if (isDark) {
            root.classList.add("dark");
            root.classList.remove("light");
        } else {
            root.classList.add("light");
            root.classList.remove("dark");
        }
    }, [isDark, appearance]);

    // 跨域 iframe 必须等握手拿到认证上下文后再创建聊天 provider。
    if (isHostManaged && !hostContext)
        return <div role="status">正在连接宿主页面…</div>;

    return (
        <ConfigProvider
            theme={{
                token: {
                    colorPrimary: accentColors[appearance.accent],
                    fontFamily:
                        '"Bahnschrift", "PingFang SC", "Microsoft YaHei", sans-serif',
                },
                algorithm: isDark
                    ? antdTheme.darkAlgorithm
                    : antdTheme.defaultAlgorithm,
            }}
        >
            {isCopilotMode ? <Copilot /> : <Workbench modules={modules} />}
        </ConfigProvider>
    );
}

// Reuse the renderer when a contract edit invalidates the entry during Vite HMR.
const reactRoot =
    (import.meta.hot?.data.reactRoot as
        | ReturnType<typeof createRoot>
        | undefined) ?? createRoot(document.getElementById("root")!);
if (import.meta.hot) import.meta.hot.data.reactRoot = reactRoot;
reactRoot.render(
    <StrictMode>
        <Root />
    </StrictMode>,
);
