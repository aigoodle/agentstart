package io.aigoodle.runtime.agentscope;

import static io.aigoodle.runtime.agentscope.DefaultAgentScopeAgentFactory.digest;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import io.aigoodle.memory.WorkspaceMemoryReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Only the curated file and live daily ledgers belong to the searchable SDK memory. */
final class AgentScopeMemoryReader implements WorkspaceMemoryReader {
    private static final int MAX_DOCUMENTS = 128;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final Path workspace;

    AgentScopeMemoryReader(Path workspace) {
        this.workspace = workspace;
    }

    @Override
    public Snapshot read(String tenantId, String ownerId, List<String> appIds) {
        var documents = new ArrayList<Document>();
        String key = AgentScopeRuntime.key(tenantId, ownerId);
        Path user = workspace.resolve(digest(key));
        int remaining = MAX_BYTES;
        boolean incomplete = false;
        for (String appId : appIds) {
            Path app = user.resolve(digest(appId));
            Path root = app.resolve(key);
            Path daily = root.resolve("memory");
            try {
                if (Files.isSymbolicLink(user)
                        || Files.isSymbolicLink(app)
                        || Files.isSymbolicLink(root)
                        || Files.isSymbolicLink(daily)) {
                    incomplete = true;
                    continue;
                }
                var files = new ArrayList<Path>();
                Path curated = root.resolve("MEMORY.md");
                if (!Files.notExists(curated, NOFOLLOW_LINKS)) files.add(curated);
                if (!Files.notExists(daily, NOFOLLOW_LINKS)) {
                    try (var paths = Files.list(daily)) {
                        paths.filter(path -> path.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}\\.md"))
                                .sorted(Comparator.reverseOrder())
                                .limit(MAX_DOCUMENTS + 1)
                                .forEach(files::add);
                    }
                }
                if (files.size() > MAX_DOCUMENTS) incomplete = true;
                for (Path file : files) {
                    if (documents.size() == MAX_DOCUMENTS) return new Snapshot(documents, true);
                    if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > remaining) {
                        incomplete = true;
                        continue;
                    }
                    try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                        byte[] bytes = input.readNBytes(remaining + 1);
                        if (bytes.length > remaining) return new Snapshot(documents, true);
                        remaining -= bytes.length;
                        String content = new String(bytes, StandardCharsets.UTF_8).strip();
                        if (!content.isEmpty())
                            documents.add(new Document(
                                    appId,
                                    file.getFileName().toString(),
                                    content,
                                    Files.getLastModifiedTime(file, NOFOLLOW_LINKS)
                                            .toInstant()));
                    }
                }
            } catch (IOException | UncheckedIOException | SecurityException failure) {
                incomplete = true;
            }
        }
        return new Snapshot(documents, incomplete);
    }
}
