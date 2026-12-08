import { createContext, lazy, useContext } from 'react';
import type { ViewLoader, WorkspaceModule } from '@agentstart/sdk/modules';
import { createModuleRegistry } from '@agentstart/sdk/modules';

export function createWorkspaceRuntime(modules: readonly WorkspaceModule[]) {
    const workspaceRegistry = createModuleRegistry(modules);
    const creationModes = workspaceRegistry.creationModes.map(mode => ({
        ...mode,
        Toolbar: mode.toolbar ? lazy(mode.toolbar) : undefined,
        Suggestions: mode.suggestions ? lazy(mode.suggestions) : undefined,
    }));
    const views = new Map<ViewLoader, ReturnType<typeof lazy>>();
    function view(load: ViewLoader) {
        let component = views.get(load);
        if (!component) { component = lazy(load); views.set(load, component); }
        return component;
    }
    const workspaceViews = new Map(workspaceRegistry.pages.map(page => [page.id, {
        Page: view(page.load), Footer: page.footer ? view(page.footer) : undefined,
        Actions: page.actions ? view(page.actions) : undefined,
        Heading: page.heading ? view(page.heading) : undefined,
    }]));
    return { workspaceRegistry, workspaceViews, creationModes };
}
export type WorkspaceRuntime = ReturnType<typeof createWorkspaceRuntime>;
export const WorkspaceRuntimeContext = createContext<WorkspaceRuntime | null>(null);
export function useWorkspaceRuntime() {
    const runtime = useContext(WorkspaceRuntimeContext);
    if (!runtime) throw new Error('WorkspaceProvider is required');
    return runtime;
}
