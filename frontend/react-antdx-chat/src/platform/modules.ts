import type { ComponentType, ReactNode } from "react";
import type { ApplicationMetadata } from "./applications";

export type ViewLoader = () => Promise<{ default: ComponentType }>;

export interface WorkspacePage {
    id: string;
    path: `/${string}`;
    label: string;
    description: string;
    icon: ReactNode;
    menu?: boolean;
    application?: ApplicationMetadata;
    badge?: "tasks" | "projects" | "artifacts";
    load: ViewLoader;
    footer?: ViewLoader;
    actions?: ViewLoader;
    heading?: ViewLoader;
}

/** Trusted, build-time module. It ships in the same application deployment. */
export interface WorkspaceModule {
    id: string;
    dependsOn?: readonly string[];
    pages: readonly WorkspacePage[];
}

export function createModuleRegistry(modules: readonly WorkspaceModule[]) {
    const moduleIds = new Set<string>();
    const pageIds = new Set<string>();
    const paths = new Set<string>();
    for (const module of modules) {
        if (!module.id || moduleIds.has(module.id))
            throw new Error(`Duplicate or empty module: ${module.id}`);
        moduleIds.add(module.id);
        for (const page of module.pages) {
            if (!page.id || pageIds.has(page.id))
                throw new Error(`Duplicate or empty page: ${page.id}`);
            if (
                !/^\/[a-zA-Z0-9/_-]+$/.test(page.path) ||
                paths.has(page.path)
            ) {
                throw new Error(`Invalid or duplicate page path: ${page.path}`);
            }
            pageIds.add(page.id);
            paths.add(page.path);
        }
    }
    const visited = new Set<string>();
    const visiting = new Set<string>();
    const visit = (id: string) => {
        if (visiting.has(id))
            throw new Error(`Circular module dependency: ${id}`);
        if (visited.has(id)) return;
        const module = modules.find((item) => item.id === id);
        if (!module) throw new Error(`Unknown module dependency: ${id}`);
        visiting.add(id);
        module.dependsOn?.forEach(visit);
        visiting.delete(id);
        visited.add(id);
    };
    modules.forEach((module) => visit(module.id));
    const pages = modules.flatMap((module) =>
        module.pages.map((page) => ({ ...page, moduleId: module.id })),
    );
    return {
        modules,
        pages,
        navigation: pages.filter((page) => page.menu !== false),
        findPage: (id: string) => pages.find((page) => page.id === id),
        findPath: (path: string) => pages.find((page) => page.path === path),
    };
}

export type ModuleRegistry = ReturnType<typeof createModuleRegistry>;
