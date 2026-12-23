import { useMemo, type ReactNode } from 'react';
import { overrideWorkspacePages, type ViewLoader } from '@agentstart/sdk/modules';
import WorkspaceProvider, { type WorkspaceProviderProps } from './WorkspaceProvider';
import WorkbenchLayout from './shell/WorkbenchLayout';

export interface WorkbenchCustomization {
    brand?: string;
    logo?: ReactNode;
    sidebarFooter?: ReactNode;
    /** Replace only the view. Stable page IDs, URLs and module contributions remain intact. */
    pages?: Readonly<Record<string, ViewLoader>>;
}

export interface WorkbenchProps extends Omit<WorkspaceProviderProps, 'children'> {
    customization?: WorkbenchCustomization;
}

export default function Workbench({ customization, modules, ...props }: WorkbenchProps) {
    const installed = useMemo(() => overrideWorkspacePages(modules, customization?.pages),
        [modules, customization?.pages]);
    return <WorkspaceProvider {...props} modules={installed}>
        <WorkbenchLayout customization={customization} />
    </WorkspaceProvider>;
}
