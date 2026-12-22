package io.aigoodle.agent.service;

import com.fasterxml.jackson.databind.JsonNode;

/** Optional host policy evaluated inside the publication transaction against the exact pending draft. */
@FunctionalInterface
public interface AppPublicationCheck {
    void beforePublish(String tenantId, String appId, JsonNode draft);
}
