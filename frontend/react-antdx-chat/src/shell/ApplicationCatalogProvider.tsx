import { useOperationHistory } from "../platform/operation-history";
import { useEffect } from "react";
import type { ReactNode } from "react";
import { ApplicationsContext, WorkspacePagesContext } from "../platform/applications";
import type { WorkspaceApplication } from "../platform/applications";
import { openApplication, recordApplicationVisit } from "../platform/application-state";
import { useWorkspaceNavigation } from "../platform/navigation";
import { workspaceRegistry } from "./registry";
const applications = workspaceRegistry.pages.filter(
    (page): page is WorkspaceApplication => !!page.application,
);
export default function ApplicationCatalogProvider({
    children,
}: {
    children: ReactNode;
}) {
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
    }, [active, searchKey, recordId]);
    return (
        <ApplicationsContext.Provider value={applications}>
            <WorkspacePagesContext.Provider value={workspaceRegistry.pages}>{children}</WorkspacePagesContext.Provider>
        </ApplicationsContext.Provider>
    );
}
