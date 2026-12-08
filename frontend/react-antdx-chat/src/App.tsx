import { ConversationsContext } from "./platform/conversations";
import { AgentSkillsContext } from "./platform/agent-skills-context";
import { CreationModesContext } from "./platform/creation";
import { creationModes } from "./shell/registry";
import HomeCatalogProvider from "./shell/HomeCatalogProvider";
import ApplicationCatalogProvider from "./shell/ApplicationCatalogProvider";
import { AgentSessionProvider } from "./modules/chat";
import { WorkspaceNavigationContext } from "./platform/navigation";
import WorkbenchLayout from "./shell/WorkbenchLayout";
import WorkspaceServicesProvider from "./shell/WorkspaceServicesProvider";
import { workspaceRegistry } from "./shell/registry";
import { useWorkspaceRouter } from "./shell/useWorkspaceRouter";

export default function App() {
    const navigation = useWorkspaceRouter(workspaceRegistry);
    return (
        <WorkspaceNavigationContext.Provider value={navigation}>
            <HomeCatalogProvider>
                <ApplicationCatalogProvider>
                    <AgentSkillsContext.Provider value={workspaceRegistry.agentSkills}>
                    <AgentSessionProvider>
                        <WorkspaceServicesProvider>
                            <ConversationsContext.Provider value={workspaceRegistry.conversations}><CreationModesContext.Provider value={creationModes}><WorkbenchLayout /></CreationModesContext.Provider></ConversationsContext.Provider>
                        </WorkspaceServicesProvider>
                    </AgentSessionProvider>
                    </AgentSkillsContext.Provider>
                </ApplicationCatalogProvider>
            </HomeCatalogProvider>
        </WorkspaceNavigationContext.Provider>
    );
}
