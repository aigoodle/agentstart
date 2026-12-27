import { createContext, type ComponentType } from 'react';
import type { ChatFile } from '@agentstart/client/artifacts';
import type { BusinessCardData } from './filePreview';

/** Compact hints are presentation only. Never dispatch a component or callback from a message attribute. */
export interface FileCardStyle {
    label: string;
    icon?: 'code' | 'file' | 'panel' | 'calendar' | 'table';
    tone?: 'teal' | 'blue' | 'violet' | 'amber';
}
export const FileCardAppearance = createContext<Readonly<Record<string, FileCardStyle>>>({});

/** Hosts may register read-only viewers by server-confirmed tag, scoped to their own React tree. */
export const FileCardRenderers = createContext<Readonly<Record<string, ComponentType<BusinessCardData>>>>({});
export const EditFileContext = createContext<((file: ChatFile) => void) | null>(null);
