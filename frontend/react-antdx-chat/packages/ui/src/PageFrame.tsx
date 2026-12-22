import type { ReactNode } from 'react';
export default function PageFrame({ id, breadcrumb, title, description, actions, children }: {
    id: string; breadcrumb?: string; title: string; description: string;
    signal?: boolean; actions?: ReactNode; children: ReactNode;
}) {
    return <div className={`workspace-hub workspace-view-${id}`}>
        <header className="workspace-page-heading">
            <div>{breadcrumb && breadcrumb !== title && <div className="workspace-breadcrumb">我的工作空间 <span>/</span> {breadcrumb}</div>}<h1>{title}</h1><p>{description}</p></div>
            {actions && <div className="workspace-page-actions">{actions}</div>}
        </header>
        {children}
    </div>;
}
