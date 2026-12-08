import type { ReactNode } from "react";

export interface WorkspaceTask {
    key: string;
    storageKey: string;
    label: string;
    group?: string;
    kind?: 'chat' | 'operation';
    updatedAt?: number;
    status?: 'running' | 'completed' | 'failed' | 'cancelled' | 'interrupted';
}
export interface WorkspaceProject {
    id: string;
    name: string;
    description: string;
}
export interface WorkspaceArtifact {
    id: string;
    title: string;
    content: string;
    createdAt: string;
    conversationKey: string;
}

export interface WorkspaceTemplate {
    key: string;
    title: string;
    description: string;
    category: string;
    icon: ReactNode;
}

/** Public repository contract. The current adapter persists to this browser. */
export interface WorkspaceRepository {
    projects: WorkspaceProject[];
    assignments: Record<string, string>;
    artifacts: WorkspaceArtifact[];
    addProject(name: string, description: string): void;
    removeProject(id: string): void;
    assignTask(key: string, project: string): void;
    saveArtifact(artifact: Omit<WorkspaceArtifact, "id" | "createdAt">): void;
    removeArtifact(id: string): void;
}

/** Capabilities shared by the existing workbench pages; no implementation hooks. */
export interface WorkspaceServices {
    tasks: WorkspaceTask[];
    templates: WorkspaceTemplate[];
    workspace: WorkspaceRepository;
    requesting: boolean;
    activeTask?: string;
    onTask(key: string): void;
    onNew(): void;
    onTemplate(text: string): void;
    onDeleteTask(key: string): void;
}
