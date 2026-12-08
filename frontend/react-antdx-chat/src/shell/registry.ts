import { lazy } from "react";
import type { ViewLoader } from "../platform/modules";
import { createModuleRegistry } from "../platform/modules";
import modules from "virtual:workspace-modules";

export const workspaceRegistry = createModuleRegistry(modules);

export const creationModes = workspaceRegistry.creationModes.map(mode => ({
    ...mode,
    Toolbar: mode.toolbar ? lazy(mode.toolbar) : undefined,
    Suggestions: mode.suggestions ? lazy(mode.suggestions) : undefined,
}));

// Prepare stable component identities once, outside React render.
const views = new Map<ViewLoader, ReturnType<typeof lazy>>();
function view(load: ViewLoader) {
    let component = views.get(load);
    if (!component) {
        component = lazy(load);
        views.set(load, component);
    }
    return component;
}
export const workspaceViews = new Map(
    workspaceRegistry.pages.map((page) => [
        page.id,
        {
            Page: view(page.load),
            Footer: page.footer ? view(page.footer) : undefined,
            Actions: page.actions ? view(page.actions) : undefined,
            Heading: page.heading ? view(page.heading) : undefined,
        },
    ]),
);
