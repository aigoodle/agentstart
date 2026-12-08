import type { ReactNode } from 'react';

export function empty(icon: ReactNode, title: string, text: string, action?: ReactNode) {
  return <div className="workspace-empty"><span>{icon}</span><h3>{title}</h3><p>{text}</p>{action}</div>;
}
