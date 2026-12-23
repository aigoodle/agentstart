package io.aigoodle.memory;

/** Clear runtime-owned cached transcripts as part of personal memory deletion. */
public interface MemoryForgetListener {
    void conversationForgotten(String tenantId, String ownerId, String conversationId);

    void personForgotten(String tenantId, String ownerId);
}
