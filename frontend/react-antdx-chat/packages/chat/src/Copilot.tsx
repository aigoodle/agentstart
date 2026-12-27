import CreationTasks from './CreationTasks';
import { normalizeMessageBlocks } from '@agentstart/sdk/operation-history-model';
import HumanInput from './HumanInput';
import SubmissionDetails from './SubmissionDetails';
import type { MessageData } from '@agentstart/sdk/submission';
import BusinessComposer from './BusinessComposer';
import { EditFileContext, FileEditNotice, ARTIFACT_MEDIA_COMPONENTS, artifactMessageMarkdown, ProgressLine } from '@agentstart/ui/ArtifactMedia';
import {
  ApartmentOutlined,
  BarChartOutlined,
  CloseOutlined,
  CommentOutlined,
  CopyOutlined,
  DeleteOutlined,
  LayoutOutlined,
  PlusOutlined,
  QuestionCircleOutlined,
  ReloadOutlined,
  RocketOutlined,
} from '@ant-design/icons';
import { Actions, Bubble, Conversations, Welcome, XProvider } from '@ant-design/x';
import type { BubbleListProps, Sender } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import XMarkdown from '@ant-design/x-markdown';
import { Button, Popover, Space } from 'antd';
import type { GetRef } from 'antd';
import { clsx } from 'clsx';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import locale from '@agentstart/sdk/locale';
import ActBtn from '@agentstart/ui/ActBtn';
import AiBotIcon from '@agentstart/ui/AiBotIcon';
import AgentApprovalCard from '@agentstart/ui/AgentApprovalCard';
import BuildPanel from '@agentstart/ui/BuildPanel';
import type { AssistantCapabilityConfig, AssistantHomeConfig } from '@agentstart/client/host-bridge';
import { isEmbedded, requestClose, requestDock, requestWindowDrag } from '@agentstart/client/host-bridge';
import { useChat } from '@agentstart/client/useChat';
import { useHostContext, useHostDock, useIsDark } from '@agentstart/client/useHostBridge';

// ====== 能力卡片 / 推荐提问 (面向 PC 后台业务) ======
type CapColor = {
  bg: string;
  bgDark: string;
  iconBg: string;
  iconColor: string;
  ringDark: string;
};

const CAP_PALETTES: Record<string, CapColor> = {
  sky: {
    bg: 'linear-gradient(135deg,#f0f9ff 0%,#e0f2fe 100%)',
    bgDark: 'linear-gradient(135deg,rgba(56,189,248,0.12) 0%,rgba(59,130,246,0.10) 100%)',
    iconBg: '#ffffff',
    iconColor: '#0ea5e9',
    ringDark: 'rgba(56,189,248,0.25)',
  },
  violet: {
    bg: 'linear-gradient(135deg,#faf5ff 0%,#ede9fe 100%)',
    bgDark: 'linear-gradient(135deg,rgba(167,139,250,0.14) 0%,rgba(139,92,246,0.10) 100%)',
    iconBg: '#ffffff',
    iconColor: '#8b5cf6',
    ringDark: 'rgba(167,139,250,0.25)',
  },
  teal: {
    bg: 'linear-gradient(135deg,#f0fdfa 0%,#ccfbf1 100%)',
    bgDark: 'linear-gradient(135deg,rgba(20,184,166,0.14) 0%,rgba(13,148,136,0.10) 100%)',
    iconBg: '#ffffff',
    iconColor: '#14b8a6',
    ringDark: 'rgba(20,184,166,0.25)',
  },
  rose: {
    bg: 'linear-gradient(135deg,#fff1f2 0%,#ffe4e6 100%)',
    bgDark: 'linear-gradient(135deg,rgba(244,114,182,0.14) 0%,rgba(225,29,72,0.10) 100%)',
    iconBg: '#ffffff',
    iconColor: '#f43f5e',
    ringDark: 'rgba(244,114,182,0.25)',
  },
};

type Capability = {
  name: string;
  desc: string;
  icon: React.ReactNode;
  palette: CapColor;
  prompt: string;
};

const CAPABILITIES: Capability[] = [
  {
    name: '系统使用',
    desc: '菜单功能讲解',
    icon: <QuestionCircleOutlined />,
    palette: CAP_PALETTES.sky,
    prompt: '我是新用户, 请简单介绍这个系统的主要菜单和功能模块。',
  },
  {
    name: '业务流程',
    desc: '一图看懂业务',
    icon: <ApartmentOutlined />,
    palette: CAP_PALETTES.violet,
    prompt: '请帮我梳理一遍客户从注册到完成首次业务办理的完整流程。',
  },
  {
    name: '数据查询',
    desc: '统计看板指引',
    icon: <BarChartOutlined />,
    palette: CAP_PALETTES.teal,
    prompt: '管理者想查看本周核心指标, 该打开哪个工作台? 数据怎么解读?',
  },
  {
    name: '操作演练',
    desc: '一步步教学',
    icon: <RocketOutlined />,
    palette: CAP_PALETTES.rose,
    prompt: '请一步步教我如何在系统里发布一条带阅读统计的通知。',
  },
];

const CAP_ICONS = {
  chart: <BarChartOutlined />,
  flow: <ApartmentOutlined />,
  help: <QuestionCircleOutlined />,
  rocket: <RocketOutlined />,
};

function capabilityFromConfig(item: AssistantCapabilityConfig, index: number): Capability {
  const paletteNames = ['sky', 'violet', 'teal', 'rose'] as const;
  const color = item.color && CAP_PALETTES[item.color]
    ? item.color
    : paletteNames[index % paletteNames.length];
  const icon = item.icon && CAP_ICONS[item.icon] ? CAP_ICONS[item.icon] : CAP_ICONS.help;
  return {
    name: item.title,
    desc: item.description ?? '',
    icon,
    palette: CAP_PALETTES[color],
    prompt: item.prompt ?? item.title,
  };
}

const ALL_SUGGESTIONS = [
  '业务计划如何提交审核并发布?',
  '账单怎么批量生成并发送提醒?',
  '日程冲突怎么自动检测和处理?',
  '请假审批流程怎么发起?',
  '系统的基础参数在哪里配置?',
  '成员工作量统计在哪里查看?',
  '通知公告发布后怎么看签收率?',
  '用户画像在哪个菜单查看?',
  '运营大屏和决策大屏怎么打开?',
  '访客白名单和批次有什么区别?',
  '监控设备如何接入系统?',
  '评价体系怎么配置评分和徽章?',
];

function pickSome<T>(arr: T[], n: number): T[] {
  const copy = [...arr];
  const out: T[] = [];
  while (out.length < n && copy.length) {
    const idx = Math.floor(Math.random() * copy.length);
    out.push(copy.splice(idx, 1)[0]);
  }
  return out;
}

const RECENT_ICON_POOL = ['📐', '📝', '🎯', '🧪', '📚', '🎨', '🧮', '🤖', '🔬', '🪐'];

// XMarkdown 自定义标签：把流式返回的 <welcome data-icon="..." title="..." data-description="..."/> 映射到 @ant-design/x 的 Welcome
// html-react-parser 会把 HTML 属性按小写/带连字符原样透传，因此这里从 props 里读 kebab-case key
type WelcomeMdProps = {
  title?: React.ReactNode;
  'data-icon'?: string;
  'data-description'?: React.ReactNode;
  children?: React.ReactNode;
};
const WelcomeMd: React.FC<WelcomeMdProps> = (props) => {
  const iconUrl = props['data-icon'];
  return (
    <Welcome
      variant="borderless"
      icon={
        iconUrl ? (
          <img
            src={iconUrl}
            alt=""
            style={{ width: 48, height: 48, objectFit: 'contain' }}
          />
        ) : undefined
      }
      title={props.title}
      description={props['data-description']}
      extra={props.children}
    />
  );
};

const X_MARKDOWN_COMPONENTS = {
  ...ARTIFACT_MEDIA_COMPONENTS,
  welcome: WelcomeMd,
  'human-input': HumanInput,
  'act-btn': ActBtn,
  'build-panel': BuildPanel,
} as unknown as React.ComponentProps<typeof XMarkdown>['components'];

/**
 * LLM 有时会写成 `<act_btn>` / `<build_panel>` (下划线) —— 但 HTML5 tag 名规范
 * /DOMPurify/流式未闭合检测的正则都只认 `[a-zA-Z0-9-]`，下划线会让整段标签被丢弃。
 * 这里在渲染前统一把带下划线写法归一到带连字符的形式，两种写法都能识别。
 */
function normalizeCustomTags(html: string): string {
  return html
    .replace(/<(\/?)act_btn/gi, '<$1act-btn')
    .replace(/<(\/?)build_panel/gi, '<$1build-panel');
}

// ====== 欢迎页 (会话为空时的丰富空状态) ======
type ConversationItem = {
  key: string | number;
  label?: React.ReactNode;
  timestamp?: number;
};

const WelcomeEmpty: React.FC<{
  isDark: boolean;
  conversations: ConversationItem[];
  onAsk: (q: string) => void;
  onUseCap: (c: Capability) => void;
  onPickHistory: (key: string | number) => void;
  config?: AssistantHomeConfig;
}> = ({ isDark, conversations, onAsk, onUseCap, onPickHistory, config }) => {
  const [seed, setSeed] = useState(0);
  const suggestionPool = config?.suggestions?.length ? config.suggestions : ALL_SUGGESTIONS;
  const configuredCapabilities = config?.capabilities;
  const suggestions = useMemo(() => {
    void seed;
    return pickSome(suggestionPool, 5);
  }, [seed, suggestionPool]);
  const capabilities = useMemo(
    () => configuredCapabilities?.length
      ? configuredCapabilities.map(capabilityFromConfig)
      : CAPABILITIES,
    [configuredCapabilities],
  );

  // 取最近 4 条历史会话作为「最近对话」展示
  const recent = useMemo(() => {
    return conversations.slice(0, 4).map((c, i) => ({
      key: c.key,
      title: typeof c.label === 'string' ? c.label : `会话 ${i + 1}`,
      icon: RECENT_ICON_POOL[i % RECENT_ICON_POOL.length],
    }));
  }, [conversations]);

  return (
    <div className="copilot-welcome">
      <div className="copilot-intro">
        <div className="flex items-center gap-3">
          <div className="copilot-avatar">
            <AiBotIcon size={36} />
          </div>
          <div className="min-w-0 flex-1">
            <div className="truncate text-base font-bold text-slate-800 dark:text-zinc-100">
              {config?.title ?? 'AI 助手'}
            </div>
            <div className="mt-0.5 text-xs text-slate-500 dark:text-zinc-400">
              {config?.subtitle ?? '系统使用与业务咨询'}
            </div>
          </div>
        </div>

        <p className="relative mt-3 text-sm leading-relaxed text-slate-600 dark:text-zinc-300">
          {config?.description ?? '你好，我可以帮你梳理业务、分析数据或查找操作步骤。今天想了解什么？'}
        </p>
      </div>

      {/* ===== 能力卡片 ===== */}
      <div className="copilot-section">
        <div className="mb-3 flex items-center gap-1.5 text-sm font-semibold text-slate-800 dark:text-zinc-100">
          {config?.capabilitiesTitle ?? 'AI 能力'}
        </div>
        <div className="copilot-capabilities">
          {capabilities.map((c) => (
            <button
              key={c.name}
              type="button"
              onClick={() => onUseCap(c)}
              className="copilot-capability"
              style={{ background: isDark ? c.palette.bgDark : c.palette.bg }}
            >
              <span
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg text-[17px]"
                style={{
                  background: isDark ? 'rgba(255,255,255,0.08)' : c.palette.iconBg,
                  color: c.palette.iconColor,
                  boxShadow: isDark ? `0 0 0 1px ${c.palette.ringDark}` : '0 2px 6px rgba(0,0,0,0.04)',
                }}
              >
                {c.icon}
              </span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-sm font-semibold text-slate-800 dark:text-zinc-100">
                  {c.name}
                </span>
                <span className="mt-0.5 block truncate text-xs text-slate-500 dark:text-zinc-400">
                  {c.desc}
                </span>
              </span>
            </button>
          ))}
        </div>
      </div>

      {/* ===== 猜你想问 ===== */}
      <div className="mt-3">
        <div className="mb-2 flex items-center justify-between">
          <div className="flex items-center gap-1.5 text-sm font-semibold text-slate-800 dark:text-zinc-100">
            {config?.suggestionsTitle ?? '猜你想问'}
          </div>
          <button
            type="button"
            onClick={() => setSeed((s) => s + 1)}
            className="flex items-center gap-1 text-xs text-slate-400 hover:text-sky-500 dark:text-zinc-500"
          >
            <ReloadOutlined />
            换一批
          </button>
        </div>
        <div className="flex flex-wrap gap-2">
          {suggestions.map((q) => (
            <button
              key={q}
              type="button"
              onClick={() => onAsk(q)}
              className={clsx(
                'rounded-lg border px-3 py-2 text-left text-[13px] transition-colors',
                isDark
                  ? 'border-zinc-700 bg-zinc-900/70 text-zinc-300 hover:border-sky-700 hover:text-sky-300'
                  : 'border-slate-200 bg-white text-slate-600 hover:border-sky-300 hover:text-sky-600',
              )}
            >
              {q}
            </button>
          ))}
        </div>
      </div>

      {/* ===== 最近对话 ===== */}
      {recent.length > 0 && (
        <div className="copilot-section">
          <div className="mb-2 flex items-center gap-1.5 text-sm font-semibold text-slate-800 dark:text-zinc-100">
            最近对话
          </div>
          <div className="flex flex-col">
            {recent.map((h, i) => (
              <button
                key={String(h.key)}
                type="button"
                onClick={() => onPickHistory(h.key)}
                className={clsx(
                  'flex items-center gap-2.5 py-2 text-left transition-colors hover:bg-slate-50 dark:hover:bg-zinc-800/60',
                  i < recent.length - 1 && 'border-b border-dashed border-slate-100 dark:border-zinc-800',
                )}
              >
                <span
                  className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-base"
                  style={{
                    background: isDark
                      ? 'linear-gradient(45deg,rgba(34,211,238,0.16),rgba(45,212,191,0.16))'
                      : 'linear-gradient(45deg,#cffafe,#ccfbf1)',
                  }}
                >
                  {h.icon}
                </span>
                <span className="min-w-0 flex-1 truncate text-sm text-slate-700 dark:text-zinc-200">
                  {h.title}
                </span>
              </button>
            ))}
          </div>
        </div>
      )}

      <div className="mt-4 text-center text-[11px] text-slate-400 dark:text-zinc-500">
        {config?.footer ?? '选择一项能力或问题，开始对话'}
      </div>
    </div>
  );
};

const Copilot: React.FC = () => {
  const titleDragPointerRef = useRef<number | null>(null);
  const {
    contextHolder, editingFile, setEditingFile,
    conversations,
    curConversation,
    setCurConversation,
    messages,
    isRequesting,
    abort,
    onReload,
    invocation,
    sendMessage,
    newConversation,
    deleteConversation,
    pendingApproval,
    approvalResolving,
    decideApproval,
  } = useChat();

  const [historyOpen, setHistoryOpen] = useState(false);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const draft = drafts[curConversation] ?? '';
  const setDraft = (value: string) => setDrafts(previous => ({ ...previous, [curConversation]: value }));
  const docked = useHostDock();
  const isDark = useIsDark();
  const hostContext = useHostContext();
  const assistantConfig = hostContext?.assistant ?? undefined;
  const listRef = useRef<BubbleListRef>(null);
  const senderRef = useRef<GetRef<typeof Sender>>(null);

  useEffect(() => {
    senderRef.current?.focus({ cursor: 'end' });
  }, []);

  const submit = (val: string, submission?: MessageData) => {
    if (sendMessage(val, undefined, submission)) {
      listRef.current?.scrollTo({ top: 'bottom' });
      return true;
    }
    return false;
  };

  const sendTitleDrag = (phase: 'start' | 'move' | 'end', event: React.PointerEvent) => {
    requestWindowDrag(phase, { screenX: event.screenX, screenY: event.screenY });
  };

  const onTitlePointerDown = (event: React.PointerEvent<HTMLDivElement>) => {
    if (!isEmbedded || docked || event.button !== 0) return;
    if ((event.target as Element).closest('button, a, input, [data-no-window-drag]')) return;
    event.preventDefault();
    titleDragPointerRef.current = event.pointerId;
    event.currentTarget.setPointerCapture(event.pointerId);
    sendTitleDrag('start', event);
  };

  const onTitlePointerMove = (event: React.PointerEvent<HTMLDivElement>) => {
    if (titleDragPointerRef.current !== event.pointerId) return;
    event.preventDefault();
    sendTitleDrag('move', event);
  };

  const finishTitleDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    if (titleDragPointerRef.current !== event.pointerId) return;
    titleDragPointerRef.current = null;
    sendTitleDrag('end', event);
    if (event.currentTarget.hasPointerCapture(event.pointerId)) {
      event.currentTarget.releasePointerCapture(event.pointerId);
    }
  };

  // 重试：找到该助手消息前最近的用户提问内容，重新发起 Chat 请求
  const userQueryFor = (id: string | number): string => {
    const idx = messages.findIndex((m) => m.id === id);
    for (let i = idx - 1; i >= 0; i -= 1) {
      if (messages[i].message.role === 'user') {
        const c = messages[i].message.content;
        return typeof c === 'string' ? c : String((c as { text?: string } | undefined)?.text ?? '');
      }
    }
    return '';
  };

  const roles: BubbleListProps['role'] = {
    // 助手：去掉头像，极浅灰底气泡。内容宽度顺其自然 —— 短答案 (如 "42")
    // 只包住文字，长答案 / 代码块 / 表格会自动撑开到最大宽度。之前写死
    // {@code width: '100%'} 让 "好的" 两个字的气泡也横跨整个对话区，视觉上
    // 像半屏空白灰条，这里去掉硬约束只保留 maxWidth 上限。
    assistant: {
      placement: 'start',
      loadingRender: () => <ProgressLine>正在思考…</ProgressLine>,
      variant: 'filled',
      styles: {
        content: {
          background: isDark ? '#262626' : '#f5f6f8',
          color: isDark ? '#e5e7eb' : '#1e293b',
          maxWidth: '100%',
        },
        footer: {
          marginBlockStart: 4,
        },
      },
      footer: (content, info) => {
        if (info.status === 'updating' || info.status === 'loading' || info.key == null) return null;
        const id = info.key;
        return (
          <Actions
            styles={{
              root: { color: isDark ? '#a3a3a3' : '#9ca3af' },
              item: { color: isDark ? '#a3a3a3' : '#9ca3af' },
            }}
            items={[
              {
                key: 'retry',
                label: locale.retry,
                icon: <ReloadOutlined />,
                onItemClick: () => onReload(id, { query: userQueryFor(id) }, { extraInfo: {} }),
              },
              {
                key: 'copy',
                actionRender: <Actions.Copy text={String(content)} icon={<CopyOutlined />} />,
              },
            ]}
          />
        );
      },
      contentRender: (content, info) => {
        const text = typeof content === 'string' ? content : String(content ?? '');
        const isStreaming = info.status === 'updating' || info.status === 'loading';
        const message = messages.find(item => item.id === info.key)?.message;
        const blocks = normalizeMessageBlocks((message?.content as { blocks?: unknown } | undefined)?.blocks);
        return (<CreationTasks text={text} streaming={isStreaming} taskCards={message?.taskCards} progress={message?.progress} generatingFile={message?.generatingFile} blocks={blocks} renderBlockMedia>
          {body => <XMarkdown
            paragraphTag="div"
            className={isDark ? 'x-markdown-dark' : 'x-markdown-light'}
            components={X_MARKDOWN_COMPONENTS}
            streaming={{
              hasNextChunk: isStreaming,
              enableAnimation: true,
            }}
          >
            {normalizeCustomTags(artifactMessageMarkdown(body))}
          </XMarkdown>}
        </CreationTasks>);
      },
    },
    // 用户：去掉头像，用浅蓝底气泡与助手内容区分
    user: {
      placement: 'end',
      variant: 'filled',
      styles: {
        content: {
          background: isDark ? '#1e3a5f' : '#e0edff',
          color: isDark ? '#e5e7eb' : '#1e293b',
        },
      },
    },
  };

  return (
    <XProvider>
      {contextHolder}
      <div className="copilot-view flex h-dvh w-full flex-col overflow-hidden">
        {/* ============= 头部 ============= */}
        <div
          className={clsx(
            'flex h-14 shrink-0 items-center justify-between border-b border-[var(--ws-line)] pr-2 pl-4',
            isEmbedded && !docked && 'cursor-move touch-none select-none',
          )}
          onPointerDown={onTitlePointerDown}
          onPointerMove={onTitlePointerMove}
          onPointerUp={finishTitleDrag}
          onPointerCancel={finishTitleDrag}
          onLostPointerCapture={finishTitleDrag}
        >
          <div className="flex items-center gap-2 text-[15px] font-semibold text-slate-800 dark:text-zinc-100">
            <AiBotIcon size={26} />
            <span className="text-slate-800 dark:text-zinc-100">
              {assistantConfig?.title ?? locale.brandTitle}
            </span>
          </div>
          <Space size={0}>
            <Button
              type="text"
              icon={<PlusOutlined />}
              title={locale.newConversation}
              onClick={() => newConversation()}
            />
            <Popover
              open={historyOpen}
              onOpenChange={setHistoryOpen}
              trigger="click"
              placement="bottomRight"
              styles={{ content: { padding: 0 } }}
              content={
                <Conversations
                  className="copilot-scrollbar max-h-[480px] w-[280px] overflow-auto [&_.ant-conversations-list]:ps-0"
                  items={conversations.map((i) =>
                    i.key === curConversation
                      ? { ...i, label: `[${locale.curConversation}] ${i.label}` }
                      : i,
                  )}
                  activeKey={curConversation}
                  groupable
                  styles={{ item: { padding: '0 8px' } }}
                  onActiveChange={(val) => {
                    setCurConversation(String(val));
                    setHistoryOpen(false);
                  }}
                  menu={(conversation) => ({
                    items: [
                      {
                        label: locale.delete,
                        key: 'delete',
                        icon: <DeleteOutlined />,
                        danger: true,
                        onClick: () => {
                          void deleteConversation(String(conversation.key));
                        },
                      },
                    ],
                  })}
                />
              }
            >
              <Button type="text" icon={<CommentOutlined />} title={locale.curConversation} />
            </Popover>
            {isEmbedded && (
              <Button
                type={docked ? 'primary' : 'text'}
                icon={<LayoutOutlined />}
                title={docked ? locale.undock : locale.dock}
                onClick={() => requestDock(!docked)}
              />
            )}
            {isEmbedded && (
              <Button type="text" icon={<CloseOutlined />} onClick={() => requestClose()} />
            )}
          </Space>
        </div>

        {/* ============= 消息区 ============= */}
        <div
          className={clsx(
            'copilot-scrollbar min-h-0 flex-1 overflow-auto py-4',
            '[&_.ant-bubble-content-updating]:bg-[linear-gradient(90deg,#ff6b23_0%,#af3cb8_31%,#53b6ff_89%)]',
            '[&_.ant-bubble-content-updating]:bg-[length:100%_2px]',
            '[&_.ant-bubble-content-updating]:bg-no-repeat',
            '[&_.ant-bubble-content-updating]:bg-bottom',
            // AI（start 气泡）：body 层占满行宽当"轨道"（避免头像与气泡挤在一起），
            // 但 content 层 —— 也就是灰色底 —— 走 max-w-full 上限而不硬撑，
            // 短答案 "好的" 就只包住两个字，长答案 / 表格 / 代码块自动撑到可视区宽度。
            '[&_.ant-bubble-start]:w-full',
            '[&_.ant-bubble-start_.ant-bubble-body]:w-full',
            '[&_.ant-bubble-start_.ant-bubble-content]:max-w-full',
            '[&_.ant-bubble-start_.ant-bubble-content]:!w-fit',
          )}
        >
          {messages.length ? (
            <EditFileContext.Provider value={setEditingFile}>
            <Bubble.List
              ref={listRef}
              style={{ height: '100%', paddingInline: 0 }}
              items={messages.map((i) => ({
                role: i.message.role,
                content:
                  typeof i.message.content === 'string'
                    ? i.message.content
                    : ((i.message.content as { text?: string } | undefined)?.text ?? ''),
                key: i.id,
                status: i.status,
                loading: i.status === 'loading',
                extraInfo: i.extraInfo,
              }))}
              role={{ ...roles, user: { ...roles.user, contentRender: (content, info) => <><div style={{ whiteSpace: 'pre-wrap' }}>{String(content ?? '')}</div><SubmissionDetails value={(messages.find(item => item.id === info.key)?.message as { data?: MessageData; submission?: unknown } | undefined)?.data ?? (messages.find(item => item.id === info.key)?.message as { submission?: unknown } | undefined)?.submission} /></> } }}
            />
          </EditFileContext.Provider>
          ) : (
            <WelcomeEmpty
              isDark={isDark}
              conversations={conversations}
              onAsk={value => invocation.legacy ? submit(value) : setDraft(value)}
              onUseCap={(c) => invocation.legacy ? submit(c.prompt) : setDraft(c.prompt)}
              onPickHistory={(key) => setCurConversation(String(key))}
              config={assistantConfig?.home}
            />
          )}
        </div>

        {/* ============= 输入区 ============= */}
        <div className="shrink-0 border-t border-[var(--ws-line)] bg-[var(--ws-surface)] p-3">
          <AgentApprovalCard
            approval={pendingApproval}
            loading={approvalResolving}
            onDecision={(decision) => void decideApproval(decision)}
          />
          <FileEditNotice file={editingFile} clear={() => setEditingFile()} />
          <BusinessComposer
            invocation={invocation}
            senderRef={senderRef}
            draft={draft}
            onDraftChange={setDraft}
            values={{}}
            onValuesChange={() => {}}
            key={curConversation}
            loading={isRequesting}
            extension={{ id: 'agent-copilot', placeholder: locale.placeholder, submit: (text, _values, submission) => submit(text, submission) }}
            onCancel={() => abort()}
            autoSize={{ minRows: 1, maxRows: 6 }}
          />
        </div>
      </div>
    </XProvider>
  );
};

export default Copilot;
