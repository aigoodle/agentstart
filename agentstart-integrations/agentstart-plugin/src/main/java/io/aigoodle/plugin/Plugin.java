package io.aigoodle.plugin;

import java.util.List;

/** A business capability. Implement as a Spring bean in an optional Maven starter. */
public interface Plugin {
    PluginManifest manifest();

    /** Optional server-only inputs. Surfaces are assigned by the host, never by action arguments. */
    record InternalInput(String surface, String actionId, String schema) {}

    default List<InternalInput> internalInputs() {
        return List.of();
    }

    PluginResult execute(PluginInvocation invocation, PluginContext context);
}
