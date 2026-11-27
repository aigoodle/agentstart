import { createContext, useContext } from "react";
import type { WorkspacePage } from "./modules";

export interface ApplicationMetadata {
    category: string;
    summary: string;
    tags: string[];
}
export type WorkspaceApplication = WorkspacePage & {
    application: ApplicationMetadata;
    moduleId: string;
};
export const ApplicationsContext = createContext<
    readonly WorkspaceApplication[]
>([]);
export function useApplications() {
    return useContext(ApplicationsContext);
}
export function searchApplications(
    items: readonly WorkspaceApplication[],
    query: string,
    category = "全部",
) {
    const terms = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
    return items.filter(
        (item) =>
            (category === "全部" || item.application.category === category) &&
            terms.every((term) =>
                [
                    item.label,
                    item.application.summary,
                    ...item.application.tags,
                    item.application.category,
                ]
                    .join(" ")
                    .toLowerCase()
                    .includes(term),
            ),
    );
}
