import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useWorkspaceRuntime } from './registry';
import ModuleOutlet from './ModuleOutlet';

/** Render the active page and its slots inside a WorkspaceProvider, without the workbench sidebar. */
export default function WorkspaceOutlet({ fallbackPageId = 'home' }: { fallbackPageId?: string }) {
    const { workspaceRegistry, workspaceViews } = useWorkspaceRuntime();
    const { location, navigate } = useWorkspaceNavigation();
    const page = workspaceRegistry.findPath(location.path);
    const views = page && workspaceViews.get(page.id);
    const fallback = !views && workspaceRegistry.findPage(fallbackPageId);
    const record = location.search.get('record') ?? location.search.get('task') ?? '';
    return <>
        {page && (views?.Heading || views?.Actions) && (
            <div className="workspace-module-tools">
                {views.Heading && <ModuleOutlet view={views.Heading} pageId={`${page.id}:heading`} />}
                {views.Actions && <ModuleOutlet view={views.Actions} pageId={`${page.id}:actions`} />}
            </div>
        )}
        <main className="min-h-0 flex-1 overflow-y-auto" key={`${page?.id || location.path}:${record}`}>
            {page && views ? (
                <ModuleOutlet view={views.Page} pageId={page.id} />
            ) : (
                <div className="p-10 text-center" role="alert">
                    <h1>找不到这个页面</h1>
                    <p className="mt-2">地址可能已失效，请检查链接。</p>
                    {fallback && <button className="mt-4 underline" onClick={() => navigate(fallback.id)}>
                        返回{fallback.label}
                    </button>}
                </div>
            )}
        </main>
        {page && views?.Footer && <ModuleOutlet view={views.Footer} pageId={`${page.id}:footer`} />}
    </>;
}
