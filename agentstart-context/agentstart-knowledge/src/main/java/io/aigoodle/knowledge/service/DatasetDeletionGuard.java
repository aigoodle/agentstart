package io.aigoodle.knowledge.service;

/** Host modules can reject deletion while applications still reference this tenant's dataset. */
@FunctionalInterface
public interface DatasetDeletionGuard {
    void check(String tenantId, String datasetId);
}
