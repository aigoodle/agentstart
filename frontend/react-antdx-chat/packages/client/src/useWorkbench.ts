import { useState } from "react";
import { createId } from "@agentstart/sdk/id";
import type { WorkspaceProject, WorkspaceArtifact, WorkspaceRepository } from "@agentstart/sdk/workspace";

interface WorkspaceData {
    projects: WorkspaceProject[];
    assignments: Record<string, string>;
    artifacts: WorkspaceArtifact[];
}
const storageKey = "agentstart.workbench.v1";
function load(): WorkspaceData {
    try {
        const value = JSON.parse(localStorage.getItem(storageKey) || "{}");
        return {
            projects: Array.isArray(value.projects)
                ? value.projects.filter(
                      (p: WorkspaceProject) =>
                          typeof p?.id === "string" &&
                          typeof p?.name === "string" &&
                          typeof p?.description === "string",
                  )
                : [],
            assignments:
                value.assignments &&
                typeof value.assignments === "object" &&
                !Array.isArray(value.assignments)
                    ? (Object.fromEntries(
                          Object.entries(value.assignments).filter(
                              ([, v]) => typeof v === "string",
                          ),
                      ) as Record<string, string>)
                    : {},
            artifacts: Array.isArray(value.artifacts)
                ? value.artifacts.filter(
                      (a: WorkspaceArtifact) =>
                          typeof a?.id === "string" &&
                          typeof a?.title === "string" &&
                          typeof a?.content === "string" &&
                          typeof a?.createdAt === "string" &&
                          typeof a?.conversationKey === "string",
                  )
                : [],
        };
    } catch {
        return { projects: [], assignments: {}, artifacts: [] };
    }
}
export function useWorkbench(): WorkspaceRepository {
    const [data, setData] = useState(load);
    const update = (next: WorkspaceData) => {
        // Let callers report storage errors; never pretend an artifact was saved.
        localStorage.setItem(storageKey, JSON.stringify(next));
        setData(next);
    };
    return {
        ...data,
        addProject(name: string, description: string) {
            update({
                ...data,
                projects: [
                    ...data.projects,
                    { id: createId(), name, description },
                ],
            });
        },
        removeProject(id: string) {
            update({
                ...data,
                projects: data.projects.filter((p) => p.id !== id),
                assignments: Object.fromEntries(
                    Object.entries(data.assignments).filter(
                        ([, project]) => project !== id,
                    ),
                ),
            });
        },
        assignTask(key: string, project: string) {
            update({
                ...data,
                assignments: { ...data.assignments, [key]: project },
            });
        },
        saveArtifact(artifact: Omit<WorkspaceArtifact, "id" | "createdAt">) {
            update({
                ...data,
                artifacts: [
                    {
                        ...artifact,
                        id: createId(),
                        createdAt: new Date().toISOString(),
                    },
                    ...data.artifacts,
                ],
            });
        },
        removeArtifact(id: string) {
            update({
                ...data,
                artifacts: data.artifacts.filter((a) => a.id !== id),
            });
        },
    };
}
