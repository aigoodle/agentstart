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
            <ApplicationCatalogProvider>
                <AgentSessionProvider>
                    <WorkspaceServicesProvider>
                        <WorkbenchLayout />
                    </WorkspaceServicesProvider>
                </AgentSessionProvider>
            </ApplicationCatalogProvider>
        </WorkspaceNavigationContext.Provider>
    );
}
