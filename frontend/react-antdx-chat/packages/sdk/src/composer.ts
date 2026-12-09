import type { MessageData, SelectionSnapshot, SubmissionTag } from './submission';
import type { ComponentType } from 'react';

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
    buildData?: (values: TValues) => { parameters: unknown; skills?: SelectionSnapshot[]; tools?: SelectionSnapshot[] };
    describe?: (values: TValues) => SubmissionTag[];
    validate?: (draft: string, values: TValues) => string | undefined;
    /** false means the transport did not accept the message; preserve the draft. */
    submit: (draft: string, values: TValues, data: MessageData) => boolean | void | Promise<boolean | void>;
}
