package io.aigoodle.memory;

/** Lifecycle tier of a memory item. */
public enum MemoryTier {
    /** Turn-local, bounded and never persisted. */
    WORKING,
    /** Permanent conversation transcript, independent of personal short-term TTL. */
    CONVERSATION,
    /** Personal recent context shared across applications with a configurable TTL. */
    SHORT_TERM,
    /** Curated facts and experiences retained across conversations. */
    LONG_TERM
}
