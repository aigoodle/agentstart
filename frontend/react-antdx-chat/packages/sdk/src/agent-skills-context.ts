import { createContext, useContext } from 'react';
import type { RegisteredAgentSkill } from './agent-skills';
export const AgentSkillsContext = createContext<readonly RegisteredAgentSkill[]>([]);
export const AgentSkillActionsContext = createContext<{ startWithSkill: (key: string) => void } | null>(null);
export const useAgentSkillActions = () => useContext(AgentSkillActionsContext);
export const useAgentSkills = () => useContext(AgentSkillsContext);
