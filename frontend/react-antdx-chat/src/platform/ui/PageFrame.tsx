import type { ReactNode } from 'react';

export default function PageFrame({ id, breadcrumb, title, description, signal, children }: {
  id: string;
  breadcrumb: string;
  title: string;
  description: string;
  signal?: boolean;
  children: ReactNode;
}) {
  return (
    <div className={`workspace-hub workspace-view-${id}`}>
      <div className="workspace-page-heading">
        <div>
          <div className="workspace-breadcrumb">我的工作空间 <span>/</span> {breadcrumb}</div>
          <h1>{title}</h1>
          <p>{description}</p>
        </div>
        {signal && <div className="workspace-signal" aria-hidden="true">
          <div className="signal-orbit" /><div className="signal-orbit secondary" />
          <span>✦</span><i /><b />
        </div>}
      </div>
      {children}
    </div>
  );
}
