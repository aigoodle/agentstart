import { useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { GetRef } from 'antd';
import { XProvider } from '@ant-design/x';
import type { Sender } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import { AgentSkillActionsContext, useAgentSkills } from '@agentstart/sdk/agent-skills-context';
import { newConversationKey, useChat } from '@agentstart/client/useChat';
import { AgentSessionContext } from './session';

/** Adapter around the existing chat transport, shared with Copilot. */
export default function AgentSessionProvider({ children, defaultAppCode }: { children: ReactNode; defaultAppCode?: string }) {
  const chat = useChat({ defaultAppCode });
  const catalog = useAgentSkills();
  const [skillSelections, setSkillSelections] = useState<Record<string, string[]>>({});
  const selectedSkillIds = (skillSelections[chat.curConversation] ?? []).filter(id => catalog.some(skill => skill.key === id));
  const setSelectedSkillIds = (ids: string[]) => setSkillSelections(previous => ({ ...previous, [chat.curConversation]: ids.filter(id => catalog.some(skill => skill.key === id)) }));
  const [draft, setDraft] = useState('');
  const [deepThink, setDeepThink] = useState(true);
  const senderRef = useRef<GetRef<typeof Sender>>(null);
  const listRef = useRef<BubbleListRef>(null);
  const startWithSkill = (key: string) => {
    if (!catalog.some(skill => skill.key === key)) return;
    const conversation = newConversationKey();
    chat.setCurConversation(conversation);
    setDraft('');
    setSkillSelections(previous => ({ ...previous, [conversation]: [key] }));
  };
  return <XProvider>
    {chat.contextHolder}
    <AgentSessionContext.Provider value={{ ...chat, selectedSkillIds, setSelectedSkillIds, draft, setDraft, deepThink, setDeepThink, senderRef, listRef }}>
      <AgentSkillActionsContext.Provider value={{ startWithSkill }}>{children}</AgentSkillActionsContext.Provider>
    </AgentSessionContext.Provider>
  </XProvider>;
}
