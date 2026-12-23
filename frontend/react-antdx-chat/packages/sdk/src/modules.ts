import type { ConversationExtension } from "./conversations";
import type { ComponentType, ReactNode } from "react";
import type { AgentSkill } from "./agent-skills";
import type { CreationMode } from "./creation";
import type { HomeContent } from "./home-content";
import type { WorkspaceTemplate } from "./workspace";
import type { ApplicationMetadata } from "./applications";

export type ViewLoader = () => Promise<{ default: ComponentType }>;

export interface WorkspacePage {
    id: string;
    path: `/${string}`;
    label: string;
    description: string;
    icon: ReactNode;
    menu?: boolean;
    /** Legacy navigation ordering; home content is contributed by module.homeContent. */
    home?: { order?: number };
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
    /** A single sidebar application containing this module’s function pages. */
    applicationGroup?: { label: string; functions?: readonly { id: string; label: string; pageId: string; search?: Record<string, string> }[] };
    pages: readonly WorkspacePage[];
    templates?: readonly WorkspaceTemplate[];
    homeContent?: HomeContent;
    creationModes?: readonly CreationMode[];
    agentSkills?: readonly AgentSkill[];
    conversations?: readonly ConversationExtension[];
}

// Overrides targeting excluded modules are ignored for slim builds.
export function overrideWorkspacePages(
    modules: readonly WorkspaceModule[],
    overrides?: Readonly<Record<string, ViewLoader>>,
): readonly WorkspaceModule[] {
    if (!overrides) return modules;
    return modules.map(module => ({
        ...module,
        pages: module.pages.map(page => Object.hasOwn(overrides, page.id)
            ? { ...page, load: overrides[page.id] }
            : page),
    }));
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
    const conversations = modules.flatMap(module => {
        const ids = new Set<string>();
        return (module.conversations ?? []).map(extension => {
            if (!/^[a-z0-9][a-z0-9-]*$/.test(extension.id) || ids.has(extension.id) || !extension.pageIds.length || extension.pageIds.some(id => !module.pages.some(page => page.id === id))) throw new Error(`Invalid conversation extension in ${module.id}: ${extension.id}`);
            ids.add(extension.id);
            return { ...extension, moduleId: module.id, key: `${module.id}:${extension.id}` };
        });
    });
    const agentSkills = modules.flatMap(module => {
        const ids = new Set<string>();
        return (module.agentSkills ?? []).map(skill => {
            if (!/^[a-z0-9][a-z0-9-]*$/.test(skill.id) || ids.has(skill.id)) throw new Error(`Invalid or duplicate Agent skill in ${module.id}: ${skill.id}`);
            if (![skill.title, skill.description, skill.category, skill.instructions, skill.inputHint].every(value => typeof value === 'string' && value.trim())) throw new Error(`Incomplete Agent skill: ${module.id}:${skill.id}`);
            if (!module.pages.some(page => page.id === skill.pageId)) throw new Error(`Agent skill target must belong to module ${module.id}: ${skill.pageId}`);
            ids.add(skill.id);
            return { ...skill, moduleId: module.id, key: `${module.id}:${skill.id}` };
        });
    }).sort((a, b) => (a.order ?? 100) - (b.order ?? 100) || a.key.localeCompare(b.key));
    const creationIds = new Set(['agent']);
    const creationModes = modules.flatMap(module => (module.creationModes ?? []).map(mode => {
        if (!mode.id || creationIds.has(mode.id)) throw new Error(`Duplicate or reserved creation mode: ${mode.id}`);
        if (!module.pages.some(page => page.id === mode.pageId)) throw new Error(`Creation target must belong to module ${module.id}: ${mode.pageId}`);
        if (mode.conversation && !conversations.some(extension => extension.moduleId === module.id && extension.id === mode.conversation?.id && extension.pageIds.includes(mode.pageId))) throw new Error(`Creation conversation must belong to module ${module.id}`);
        creationIds.add(mode.id);
        return { ...mode, moduleId: module.id };
    })).sort((a, b) => (a.order ?? 100) - (b.order ?? 100) || a.id.localeCompare(b.id));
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
        creationModes,
        agentSkills,
        conversations,
        applicationGroups: modules.flatMap(module => {
            const children = pages.filter(page => page.moduleId === module.id && (page.application || module.applicationGroup));
            const functions = module.applicationGroup?.functions ?? children.map(page => ({ id: page.id, pageId: page.id, label: page.label, search: undefined as Record<string, string> | undefined }));
            const functionIds = new Set<string>();
            for (const item of functions) {
                if (!item.id || functionIds.has(item.id) || !children.some(page => page.id === item.pageId)) throw new Error(`Invalid application function in ${module.id}: ${item.id}`);
                functionIds.add(item.id);
            }
            return children.length ? [{ id: module.id, label: module.applicationGroup?.label ?? children[0].label, icon: children[0].icon, pages: children, functions }] : [];
        }),
        homeSources: modules.flatMap(module => module.homeContent ? [{ moduleId: module.id, content: module.homeContent }] : []),
        homeEntries: pages.filter((page) => page.home).sort((a, b) =>
            (a.home?.order ?? 100) - (b.home?.order ?? 100) || a.label.localeCompare(b.label, "zh-CN")),
        templates: modules.flatMap((module) => module.templates ?? []),
        navigation: pages.filter((page) => page.menu !== false).sort((a, b) =>
            Number(b.id === "home") - Number(a.id === "home") ||
            (a.home?.order ?? 100) - (b.home?.order ?? 100)),
        findPage: (id: string) => pages.find((page) => page.id === id),
        findPath: (path: string) => pages.find((page) => page.path === path),
    };
}

export type ModuleRegistry = ReturnType<typeof createModuleRegistry>;
