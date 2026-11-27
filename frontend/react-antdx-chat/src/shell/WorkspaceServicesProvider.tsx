import type { ReactNode } from 'react';
import { useWorkbench } from '../lib/useWorkbench';
import { useTaskServices } from '../modules/chat';
import { workspaceTemplates } from '../modules/skills';
import { WorkspaceServicesContext } from '../platform/services';

/** Composition root: replace repository adapters here, never inside business pages. */
export default function WorkspaceServicesProvider({ children }: { children: ReactNode }) {
  const workspace = useWorkbench();
  const tasks = useTaskServices();
  return <WorkspaceServicesContext.Provider value={{ ...tasks, templates: workspaceTemplates, workspace }}>
    {children}
  </WorkspaceServicesContext.Provider>;
}
