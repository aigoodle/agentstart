import { createContext, useContext } from 'react';
import type { WorkspaceServices } from './workspace';

export const WorkspaceServicesContext = createContext<WorkspaceServices | null>(null);

export function useWorkspaceServices() {
  const services = useContext(WorkspaceServicesContext);
  if (!services) throw new Error('Workspace services require WorkspaceServicesContext.Provider');
  return services;
}
