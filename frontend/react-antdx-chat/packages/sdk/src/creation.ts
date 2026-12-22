import type { ComposerExtension } from './composer';
import type { ComposerControls } from './composer';
import { createContext, useContext } from 'react';
import type { ComponentType, ReactNode } from 'react';

export interface CreationInput { draft: string; values: Record<string, string> }
export type CreationSlotProps = ComposerControls<Record<string, string>>;
export type CreationSlotLoader = () => Promise<{ default: ComponentType<CreationSlotProps> }>;
/** Trusted module code; configuration and components disappear with the module. */
export interface CreationMode {
    id: string;
    label: string;
    title: string;
    placeholder: string;
    icon: ReactNode;
    order?: number;
    tone?: 'blue' | 'rose' | 'violet';
    defaults?: Record<string, string>;
    describe?: ComposerExtension<Record<string, string>>['describe'];
    AttachmentPanel?: ComposerExtension['AttachmentPanel'];
    pageId: string;
    actionLabel: string;
    conversation?: { id: string; buildSnapshot: (input: CreationInput) => Record<string, unknown> | Promise<Record<string, unknown>> };
    buildSearch: (input: CreationInput) => Record<string, string>;
    /** Left side of the composer footer. */
    toolbar?: CreationSlotLoader;
    /** Optional suggestions or other controls below the input. */
    suggestions?: CreationSlotLoader;
}
export interface ResolvedCreationMode extends CreationMode {
    Toolbar?: ComponentType<CreationSlotProps>;
    Suggestions?: ComponentType<CreationSlotProps>;
}
export const CreationModesContext = createContext<readonly ResolvedCreationMode[]>([]);
export const useCreationModes = () => useContext(CreationModesContext);
