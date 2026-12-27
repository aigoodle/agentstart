import '@agentstart/ui/style.css';
import '@agentstart/chat/style.css';
/* eslint-disable react-refresh/only-export-components */
import { lazy, StrictMode, Suspense, useLayoutEffect } from "react";
import { createRoot } from "react-dom/client";
import { ConfigProvider, theme as antdTheme } from "antd";
import { accentColors, useAppearance } from "@agentstart/client/appearance";
// XMarkdown 浅/深色主题样式同时载入，由内容包裹层的 className 选择生效（见 App / Copilot）。
import "@ant-design/x-markdown/themes/light.css";
import "@ant-design/x-markdown/themes/dark.css";
import product from "../product/config";
import { initHostBridge, isHostManaged } from "@agentstart/client/host-bridge";
import { useHostContext, useIsDark } from "@agentstart/client/useHostBridge";

// 作为宿主 iframe 嵌入时，初始化通讯桥（发送 chat:ready 并接收 host:context）。
initHostBridge();
document.title = product.title;

// 布局模式：URL 带 ?mode=Copilot 时渲染助手式（Copilot 侧边面板）界面，否则全屏聊天。
// 仅在入口读取一次（无需路由），两种界面共用同一套 Chat 对接逻辑（useChat）。
const isCopilotMode =
    new URLSearchParams(window.location.search).get("mode")?.toLowerCase() ===
    "copilot";

// 只加载当前布局的入口。嵌入式助手无需初始化工作台注册表或业务模块。
// 分开两个加载函数，避免生产构建合并两条分支的预加载依赖。
const loadApp = isCopilotMode ? () => import("./CopilotApp") : () => import("./WorkspaceApp");
const App = lazy(() => loadApp()
    .catch(error => {
        console.error("Application entry failed to load", error);
        return { default: () => <div role="alert" className="p-8 text-center">
            <p>页面加载失败，请刷新后重试。</p>
            <button className="mt-3 underline" onClick={() => window.location.reload()}>刷新页面</button>
        </div> };
    }));

// 解析工作台外观偏好及宿主主题；Copilot 保留宿主主题。
// 同时把 dark 类同步到 <html>，让 Tailwind 的 dark: 变体随之生效。
function Root() {
    const isDark = useIsDark();
    const appearance = useAppearance();
    const hostContext = useHostContext();
    const primary = accentColors[appearance.accent];
    const accent = isDark ? { cyan: '#78d6d9', violet: '#c6a5ff', blue: '#a5adff' }[appearance.accent] : primary;

    useLayoutEffect(() => {
        const root = document.documentElement;
        root.dataset.visual = isCopilotMode ? "simple" : appearance.visual;
        root.dataset.motion = appearance.motion ? "on" : "off";
        root.style.setProperty("--wb-primary", primary);
        root.style.setProperty("--wb-accent", accent);
        root.style.colorScheme = isDark ? "dark" : "light";
        if (isDark) {
            root.classList.add("dark");
            root.classList.remove("light");
        } else {
            root.classList.add("light");
            root.classList.remove("dark");
        }
    }, [isDark, appearance, accent, primary]);

    // 跨域 iframe 必须等握手拿到认证上下文后再创建聊天 provider。
    if (isHostManaged && !hostContext)
        return <div role="status">正在连接宿主页面…</div>;

    return (
        <ConfigProvider
            theme={{
                token: {
                    colorPrimary: primary,
                    fontFamily: 'var(--ws-font)',
                    borderRadius: 9,
                    borderRadiusLG: 14,
                    colorBgLayout: isDark ? '#111217' : '#f6f7fb',
                    colorBgContainer: isDark ? '#1c1e26' : '#ffffff',
                    colorBgElevated: isDark ? '#232630' : '#ffffff',
                    colorText: isDark ? '#f2f3f8' : '#1b2030',
                    colorTextSecondary: isDark ? '#a4a8ba' : '#646b80',
                    colorBorder: isDark ? '#3a3d4a' : '#d9ddea',
                    colorBorderSecondary: isDark ? '#30323d' : '#e5e7ef',
                    colorLink: accent,
                    colorPrimaryText: accent,
                    motion: appearance.motion,
                },
                components: {
                    Button: { primaryShadow: 'none', defaultShadow: 'none', controlHeight: 36 },
                    Tabs: { itemSelectedColor: accent, itemHoverColor: accent, inkBarColor: accent },
                    Modal: { titleFontSize: 18 },
                    Tooltip: { colorBgSpotlight: '#303342' },
                },
                algorithm: isDark
                    ? antdTheme.darkAlgorithm
                    : antdTheme.defaultAlgorithm,
            }}
        >
            <Suspense fallback={<div role="status">正在加载…</div>}>
                <App />
            </Suspense>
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
