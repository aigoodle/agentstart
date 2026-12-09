import type { MessageData } from './submission';
import type { ComposerExtension } from './composer';
import type { ComposerControls } from './composer';
import { createContext, useContext } from 'react';
import type { ComponentType } from 'react';
import type { OperationRecord } from './operation-history-model';
export interface MessageBlock { renderer: string; version: 1; data: Record<string, unknown> }
export type ConversationToolbarProps = ComposerControls;
export interface ConversationResultProps { disabled?: boolean; data: Record<string, unknown>; onEdit: () => void; onReuse: () => void }
export interface ConversationRuntime {
    Result: ComponentType<ConversationResultProps>;
    Toolbar?: ComponentType<ConversationToolbarProps>;
    placeholder: string;
    describe?: ComposerExtension['describe'];
    execute: (request: { input: string; snapshot: Record<string, unknown>; pageId: string; initial: boolean; data?: MessageData; conversationId?: string; signal: AbortSignal }) => Promise<{ text: string; snapshot: Record<string, unknown>; data: Record<string, unknown> }>;
}
export interface ConversationExtension { id: string; pageIds: readonly string[]; load: () => Promise<ConversationRuntime> }
export type RegisteredConversation = ConversationExtension & { moduleId: string; key: string };
export const ConversationsContext = createContext<readonly RegisteredConversation[]>([]);
export const useConversations = () => useContext(ConversationsContext);
export const findConversation = (extensions: readonly RegisteredConversation[], record: OperationRecord) => extensions.find(item => item.key === record.conversation && item.moduleId === record.moduleId && item.pageIds.includes(record.pageId));
const cache = new WeakMap<RegisteredConversation, Promise<ConversationRuntime>>();
export function loadConversation(extension: RegisteredConversation) {
    let runtime = cache.get(extension);
    if (!runtime) { runtime = extension.load().catch(error => { cache.delete(extension); throw error; }); cache.set(extension, runtime); }
    return runtime;
}
