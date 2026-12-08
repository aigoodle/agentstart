import { createContext, useContext } from 'react';
import type { Dispatch, RefObject, SetStateAction } from 'react';
import type { GetRef } from 'antd';
import type { Sender } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import type { useChat } from '@agentstart/client/useChat';

export interface AgentSession extends ReturnType<typeof useChat> {
  selectedSkillIds: string[];
  setSelectedSkillIds: (ids: string[]) => void;
  draft: string;
  setDraft: Dispatch<SetStateAction<string>>;
  deepThink: boolean;
  setDeepThink: Dispatch<SetStateAction<boolean>>;
  senderRef: RefObject<GetRef<typeof Sender> | null>;
  listRef: RefObject<BubbleListRef | null>;
}

export const AgentSessionContext = createContext<AgentSession | null>(null);

export function useAgentSession() {
  const session = useContext(AgentSessionContext);
  if (!session) throw new Error('AgentSessionProvider is required');
  return session;
}
