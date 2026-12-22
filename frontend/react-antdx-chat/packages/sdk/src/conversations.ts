import type { TaskCard, TaskCardEvent } from './task-cards';
import type { MessageData } from './submission';
import type { ComposerExtension } from './composer';
import type { ComposerControls } from './composer';
import { createContext, useContext } from 'react';
import type { ComponentType, ReactNode } from 'react';
import type { OperationRecord } from './operation-history-model';
import type { InvocationTarget, InvocationValues } from './invocation';
export interface MessageBlock { renderer: string; version: 1; data: Record<string, unknown> }
export type ConversationToolbarProps = ComposerControls;
export interface ConversationSubmissionProps { input: string; data: MessageData; children: ReactNode }
export interface ConversationResultProps { task?: TaskCard; disabled?: boolean; data: Record<string, unknown>; onEdit: () => void; onReuse: () => void }
export interface ConversationRuntime {
    Result?: ComponentType<ConversationResultProps>;
    Toolbar?: ComponentType<ConversationToolbarProps>;
    placeholder: string;
    describe?: ComposerExtension['describe'];
    buildData?: ComposerExtension['buildData'];
    execute: (request: { input: string; snapshot: Record<string, unknown>; pageId: string; initial: boolean; history?: OperationRecord['events']; data?: MessageData; conversationId?: string; signal: AbortSignal; onProgress?: (message: string) => void; onTaskEvent?: (event: TaskCardEvent, preview?: Record<string, unknown>) => void }) => Promise<{ text: string; snapshot: Record<string, unknown>; data: Record<string, unknown> }>;
}
export interface ConversationExtension {
    /** Resolve the real gateway target independently of the launcher and history display IDs. */
    invocationTarget?: (pageId: string) => InvocationTarget | undefined;
    /** Capture the user turn before navigation. Display data is separate from the execution payload. */
    buildSubmission?: (turn: { input: string; snapshot: Record<string, unknown>; initial: boolean; data?: MessageData }) => MessageData;
    Submission?: ComponentType<ConversationSubmissionProps>;
    /** Wait for the final workflow result instead of publishing intermediate media. */
    resultTaskType?: (pageId: string) => TaskCard['type'] | undefined;
    AttachmentPanel?: ComposerExtension['AttachmentPanel'];
    id: string;
    pageIds: readonly string[];
    load: () => Promise<ConversationRuntime>;
}
export type RegisteredConversation = ConversationExtension & { moduleId: string; key: string };
/** Carry typed, unsent choices into the editor without serializing them into URLs or menu history. */
export const editorInvocations = new WeakMap<RegisteredConversation, { pageId: string; values: InvocationValues }>();
export const ConversationsContext = createContext<readonly RegisteredConversation[]>([]);
export const useConversations = () => useContext(ConversationsContext);
export const findConversation = (extensions: readonly RegisteredConversation[], record: OperationRecord) => extensions.find(item => item.key === record.conversation && item.moduleId === record.moduleId && item.pageIds.includes(record.pageId));
const cache = new WeakMap<RegisteredConversation, Promise<ConversationRuntime>>();
export function loadConversation(extension: RegisteredConversation) {
    let runtime = cache.get(extension);
    if (!runtime) { runtime = extension.load().catch(error => { cache.delete(extension); throw error; }); cache.set(extension, runtime); }
    return runtime;
}
