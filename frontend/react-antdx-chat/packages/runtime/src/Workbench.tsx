import WorkspaceProvider from './WorkspaceProvider';
import type { WorkspaceProviderProps } from './WorkspaceProvider';
import WorkbenchLayout from './shell/WorkbenchLayout';
export type WorkbenchProps = Omit<WorkspaceProviderProps, 'children'>;
export default function Workbench(props: WorkbenchProps) {
    return <WorkspaceProvider {...props}><WorkbenchLayout /></WorkspaceProvider>;
}
