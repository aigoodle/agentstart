package io.aigoodle.agent.api;

/** Trusted, request-local file support. Never serialize this hook or its resolved context. */
public interface ChatArtifactTurn {
    /** Fixed server instructions, without any file content or user input. */
    String instructions();

    /** Untrusted material to supply as a separate user message for this turn only. */
    String context(boolean memoryEnabled);

    /** Idempotent compact representation of the complete assistant reply for conversation memory. */
    String project(String rawAnswer);

    default void disableRecall() {}

    default void disableProjection() {
        disableRecall();
    }

    default String appendInstructions(String original) {
        String extra = instructions();
        if (extra == null || extra.isBlank()) return original;
        return original == null || original.isBlank() ? extra : original + "\n\n" + extra;
    }

    default String userContext(boolean memoryEnabled) {
        if (!memoryEnabled) disableRecall();
        String material = context(memoryEnabled);
        return material == null || material.isBlank() ? "" : material;
    }
}
