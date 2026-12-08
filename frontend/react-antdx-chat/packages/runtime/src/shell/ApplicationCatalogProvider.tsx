import { useOperationHistory } from "@agentstart/sdk/operation-history";
import { useEffect } from "react";
import type { ReactNode } from "react";
import { ApplicationsContext, WorkspacePagesContext } from "@agentstart/sdk/applications";
import type { WorkspaceApplication } from "@agentstart/sdk/applications";
import { openApplication, recordApplicationVisit } from "@agentstart/sdk/application-state";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";
import { useWorkspaceRuntime } from './registry';
export default function ApplicationCatalogProvider({
    children,
}: {
    children: ReactNode;
}) {
    const { workspaceRegistry } = useWorkspaceRuntime();
    const applications = workspaceRegistry.pages.filter((page): page is WorkspaceApplication => !!page.application);
    const { location } = useWorkspaceNavigation();
    const { records } = useOperationHistory();
    const recordId = (location.path === '/chat' || location.path === '/conversation') ? location.search.get('record') : null;
    const record = records.find(item => item.id === recordId);
    const active = record ? workspaceRegistry.findPage(record.pageId) : workspaceRegistry.findPath(location.path);
    const searchKey = record ? new URLSearchParams(record.search).toString() : location.search.toString();
    useEffect(() => {
        if (!active) return;
        if (active.application) recordApplicationVisit(active.id);
        if (workspaceRegistry.applicationGroups.some(group => group.pages.some(page => page.id === active.id))) {
            openApplication(active.id, Object.fromEntries([...new URLSearchParams(searchKey)].filter(([key]) => key !== 'record')));
        }
    }, [active, searchKey, recordId, workspaceRegistry]);
    return (
        <ApplicationsContext.Provider value={applications}>
            <WorkspacePagesContext.Provider value={workspaceRegistry.pages}>{children}</WorkspacePagesContext.Provider>
        </ApplicationsContext.Provider>
    );
}
