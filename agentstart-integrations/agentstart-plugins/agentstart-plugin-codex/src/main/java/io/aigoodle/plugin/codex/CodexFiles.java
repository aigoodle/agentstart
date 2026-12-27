package io.aigoodle.plugin.codex;

import io.aigoodle.plugin.codex.CodexJobs.*;

/** Store under a private staging owner and publish only inside the successful completion transaction. */
public interface CodexFiles {
    void checkInput(Caller caller, String id);

    Binary read(Caller caller, String id);

    void checkSlot(String slot);

    String stage(
            Caller caller, String jobId, String attemptId, Origin origin, String slot, String sha256, byte[] bytes);

    void publish(Caller caller, String jobId, String attemptId, Upload upload);
}
