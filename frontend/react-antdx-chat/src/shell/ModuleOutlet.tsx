import { Component, Suspense } from 'react';
import type { ComponentType, ErrorInfo, ReactNode } from 'react';
class ModuleBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  componentDidCatch(error: Error, info: ErrorInfo) { console.error('Workspace module failed', error, info); }
  render() {
    if (this.state.failed) return <div role="alert" className="p-8 text-center">
      <p>此板块暂时无法显示，请刷新页面重试。</p>
      <button className="mt-3 underline" onClick={() => window.location.reload()}>刷新页面</button>
    </div>;
    return this.props.children;
  }
}

export default function ModuleOutlet({ view: View, pageId }: { view: ComponentType; pageId: string }) {
  return <ModuleBoundary key={pageId}>
    <Suspense fallback={<div role="status" className="p-6 text-center">正在加载…</div>}>
      <View />
    </Suspense>
  </ModuleBoundary>;
}
