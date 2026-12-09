import { useMemo } from 'react';
import type { ReactNode } from 'react';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import type { HomeContentLoader } from '@agentstart/sdk/home-content';
import type { TextGenerator } from '@agentstart/sdk/text-generation';
import { WorkspaceNavigationContext } from '@agentstart/sdk/navigation';
import { AgentSkillsContext } from '@agentstart/sdk/agent-skills-context';
import { ConversationsContext } from '@agentstart/sdk/conversations';
import { CreationModesContext } from '@agentstart/sdk/creation';
import { AgentSessionProvider } from '@agentstart/chat';
import { createWorkspaceRuntime, WorkspaceRuntimeContext } from './shell/registry';
import { useWorkspaceRouter } from './shell/useWorkspaceRouter';
import HomeCatalogProvider from './shell/HomeCatalogProvider';
import ApplicationCatalogProvider from './shell/ApplicationCatalogProvider';
import WorkspaceServicesProvider from './shell/WorkspaceServicesProvider';

export interface WorkspaceProviderProps {
    modules: readonly WorkspaceModule[];
    children: ReactNode;
    loadHomeContent?: HomeContentLoader;
    generateText?: TextGenerator;
}
/** Supply the same SDK contexts to a complete workbench or embedded business components. */
export default function WorkspaceProvider({ modules, children, loadHomeContent, generateText }: WorkspaceProviderProps) {
    const runtime = useMemo(() => createWorkspaceRuntime(modules), [modules]);
    const navigation = useWorkspaceRouter(runtime.workspaceRegistry);
    return <WorkspaceRuntimeContext.Provider value={runtime}>
        <WorkspaceNavigationContext.Provider value={navigation}>
            <HomeCatalogProvider load={loadHomeContent}>
                <ApplicationCatalogProvider>
                    <AgentSkillsContext.Provider value={runtime.workspaceRegistry.agentSkills}>
                        <AgentSessionProvider defaultAppCode="agent">
                            <WorkspaceServicesProvider generateText={generateText}>
                                <ConversationsContext.Provider value={runtime.workspaceRegistry.conversations}>
                                    <CreationModesContext.Provider value={runtime.creationModes}>{children}</CreationModesContext.Provider>
                                </ConversationsContext.Provider>
                            </WorkspaceServicesProvider>
                        </AgentSessionProvider>
                    </AgentSkillsContext.Provider>
                </ApplicationCatalogProvider>
            </HomeCatalogProvider>
        </WorkspaceNavigationContext.Provider>
    </WorkspaceRuntimeContext.Provider>;
}
