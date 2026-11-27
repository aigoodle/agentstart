import { lazy } from "react";
import type { ViewLoader } from "../platform/modules";
import { createModuleRegistry } from "../platform/modules";
import assistant from "../modules/assistant";
import home from "../modules/home";
import tasks from "../modules/tasks";
import projects from "../modules/projects";
import skills from "../modules/skills";
import artifacts from "../modules/artifacts";
import chat from "../modules/chat";
import erp from "../modules/erp";
import applications from "../modules/applications";
import studio from "../modules/studio";
import mes from "../modules/mes";
import aps from "../modules/aps";
import engineering from "../modules/engineering";

/** The only composition list to change when installing a business module. */
export const workspaceRegistry = createModuleRegistry([
    home,
    assistant,
    applications,
    tasks,
    projects,
    skills,
    artifacts,
    erp,
    studio,
    mes,
    aps,
    engineering,
    chat,
]);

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
