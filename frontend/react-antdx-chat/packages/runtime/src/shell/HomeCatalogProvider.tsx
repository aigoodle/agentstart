import { useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { HomeCatalogContext } from '@agentstart/sdk/home';
import { createHomeCatalog, defineHomeContent } from '@agentstart/sdk/home-content';
import type { HomeContentLoader, HomeContentSource } from '@agentstart/sdk/home-content';
import { useWorkspaceRuntime } from './registry';

/** Optional API loader replaces each returned module's local JSON, retaining local content on failure. */
export default function HomeCatalogProvider({ children, load }: { children: ReactNode; load?: HomeContentLoader }) {
    const { workspaceRegistry } = useWorkspaceRuntime();
    const [remote, setRemote] = useState<{ loader: HomeContentLoader; sources: HomeContentSource[] } | null>(null);
    useEffect(() => {
        if (!load) return;
        const controller = new AbortController();
        void Promise.resolve().then(() => load(controller.signal)).then(sources => {
            const validated = sources.map(source => ({ moduleId: source.moduleId, content: defineHomeContent(source.content) }));
            if (!controller.signal.aborted) setRemote({ loader: load, sources: validated });
        }).catch(error => {
            if (!controller.signal.aborted) console.warn('首页内容加载失败，继续使用本地内容。', error);
        });
        return () => controller.abort();
    }, [load]);
    const catalog = useMemo(() => {
        const sources = remote?.loader === load ? remote?.sources ?? [] : [];
        const replaced = new Set(sources.map(source => source.moduleId));
        return createHomeCatalog(workspaceRegistry.pages, [
            ...workspaceRegistry.homeSources.filter(source => !replaced.has(source.moduleId)), ...sources,
        ]);
    }, [remote, load, workspaceRegistry]);
    return <HomeCatalogContext.Provider value={catalog}>{children}</HomeCatalogContext.Provider>;
}
