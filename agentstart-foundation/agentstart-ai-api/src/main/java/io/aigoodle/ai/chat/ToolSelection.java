package io.aigoodle.ai.chat;
/** Explicit tool selection policy; a named selection requires a registered tool name. */
public record ToolSelection(Mode mode, String toolName) {
    public enum Mode {
        AUTO,
        NONE,
        REQUIRED,
        NAMED
    }

    public ToolSelection {
        java.util.Objects.requireNonNull(mode);
        if (mode == Mode.NAMED && (toolName == null || toolName.isBlank()))
            throw new IllegalArgumentException("Named tool selection requires a name");
    }
}
