import type { MessageData, SelectionSnapshot, SubmissionTag } from './submission';
import type { ComponentType, Ref } from 'react';
import type { ArtifactFile } from './artifacts';

/** A module may replace the standard pasted-image tray for one turn. */
export interface PreparedAttachments {
    files: ArtifactFile[];
    parameters: Record<string, unknown>;
    tags: SubmissionTag[];
    clear: () => void;
}
export interface AttachmentController {
    paste: (files: File[]) => void;
    prepare: () => Promise<PreparedAttachments>;
    cancel: () => void;
}
export type AttachmentPanel = ComponentType<{ disabled: boolean; ref: Ref<AttachmentController> }>;

/** Module-owned parameters; the chat package never interprets business fields. */
export interface ComposerControls<TValues = Record<string, unknown>> {
    draft: string;
    setDraft: (draft: string) => void;
    values: TValues;
    onChange: (values: TValues) => void;
    setValue: <K extends keyof TValues>(key: K, value: TValues[K]) => void;
    disabled: boolean;
}

export interface ComposerExtension<TValues = Record<string, unknown>> {
    /** Stable, module-qualified business identity. Session identity belongs to the host. */
    id: string;
    placeholder: string;
    Toolbar?: ComponentType<ComposerControls<TValues>>;
    Context?: ComponentType<ComposerControls<TValues>>;
    AttachmentPanel?: AttachmentPanel;
    buildData?: (values: TValues) => { parameters: unknown; skills?: SelectionSnapshot[]; tools?: SelectionSnapshot[] };
    describe?: (values: TValues) => SubmissionTag[];
    validate?: (draft: string, values: TValues) => string | undefined;
    /** false means the transport did not accept the message; preserve the draft. */
    submit: (draft: string, values: TValues, data: MessageData, turnParameters?: Record<string, unknown>) => boolean | void | Promise<boolean | void>;
}
