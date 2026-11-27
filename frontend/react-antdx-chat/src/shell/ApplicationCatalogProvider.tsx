import { useEffect } from "react";
import type { ReactNode } from "react";
import { ApplicationsContext } from "../platform/applications";
import type { WorkspaceApplication } from "../platform/applications";
import { recordApplicationVisit } from "../platform/application-state";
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
    const active = applications.find((item) => item.path === location.path)?.id;
    useEffect(() => {
        if (active) recordApplicationVisit(active);
    }, [active]);
    return (
        <ApplicationsContext.Provider value={applications}>
            {children}
        </ApplicationsContext.Provider>
    );
}
