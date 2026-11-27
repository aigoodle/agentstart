import { useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { GetRef } from 'antd';
import { XProvider } from '@ant-design/x';
import type { Sender } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import { useChat } from '../../lib/useChat';
import { AgentSessionContext } from './session';

/** Adapter around the existing chat transport, shared with Copilot. */
export default function AgentSessionProvider({ children }: { children: ReactNode }) {
  const chat = useChat();
  const [draft, setDraft] = useState('');
  const [deepThink, setDeepThink] = useState(true);
  const senderRef = useRef<GetRef<typeof Sender>>(null);
  const listRef = useRef<BubbleListRef>(null);
  return <XProvider>
    {chat.contextHolder}
    <AgentSessionContext.Provider value={{ ...chat, draft, setDraft, deepThink, setDeepThink, senderRef, listRef }}>
      {children}
    </AgentSessionContext.Provider>
  </XProvider>;
}
