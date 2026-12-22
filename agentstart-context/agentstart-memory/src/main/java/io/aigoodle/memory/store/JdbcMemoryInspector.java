package io.aigoodle.memory.store;

import static io.aigoodle.memory.store.JdbcMemoryStore.containsPattern;
import static io.aigoodle.memory.store.JdbcMemoryStore.toInstant;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryInspector;
import io.aigoodle.memory.WorkspaceMemoryReader;
import io.aigoodle.memory.mapper.MemoryInspectionMapper;
import io.aigoodle.memory.mapper.MemoryInspectionMapper.EntryRow;
import io.aigoodle.memory.mapper.MemoryInspectionMapper.Scope;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Stream;

public final class JdbcMemoryInspector implements MemoryInspector {
    private static final int MAX_APPS = 64;
    private final MemoryInspectionMapper mapper;
    private final WorkspaceMemoryReader workspace;

    public JdbcMemoryInspector(MemoryInspectionMapper mapper, WorkspaceMemoryReader workspace) {
        this.mapper = mapper;
        this.workspace = workspace;
    }

    private static long offset(int page, int size) {
        if (page < 1 || size < 1 || size > 50) throw new IllegalArgumentException("Invalid memory page");
        return (long) (page - 1) * size;
    }

    private static String normalize(String keyword) {
        String text = keyword == null ? "" : keyword.strip().toLowerCase(Locale.ROOT);
        if (text.length() > 256) throw new IllegalArgumentException("Search text is too long");
        return text;
    }

    private static Scope scope(String text) {
        return new Scope(
                UserContextHolder.currentTenantId(),
                LocalDateTime.now(ZoneOffset.UTC),
                text.isEmpty() ? null : containsPattern(text));
    }

    @Override
    public Owners owners(String keyword, int page, int pageSize) {
        long offset = offset(page, pageSize);
        Scope scope = scope(normalize(keyword));
        long total = mapper.countOwners(scope);
        if (offset >= total) return new Owners(List.of(), total);
        var rows = mapper.selectOwners(scope, pageSize, offset).stream()
                .map(row -> new Owner(row.ownerId(), row.conversations(), toInstant(row.updatedAt())))
                .toList();
        return new Owners(rows, total);
    }

    @Override
    public Result search(Query query) {
        if (query.ownerId() == null || query.ownerId().isBlank() || query.view() == null)
            throw new IllegalArgumentException("Memory owner and view are required");
        long offset = offset(query.page(), query.pageSize());
        String text = normalize(query.keyword());
        Scope scope = scope(text);
        var snapshot = notebooks(scope, query);
        var notes = snapshot.documents().stream()
                .filter(doc -> text.isEmpty()
                        || doc.content().toLowerCase(Locale.ROOT).contains(text)
                        || doc.appId().toLowerCase(Locale.ROOT).contains(text))
                .toList();
        var counts = new EnumMap<View, Long>(View.class);
        for (View view : View.values()) counts.put(view, 0L);
        for (var row : mapper.countByTier(scope, query)) {
            counts.put(row.tier(), row.total());
            counts.merge(View.REVIEW, row.flagged(), Long::sum);
        }
        counts.merge(View.LONG_TERM, (long) notes.size(), Long::sum);
        counts.put(View.ALL, counts.get(View.SHORT_TERM) + counts.get(View.LONG_TERM));
        long total = counts.get(query.view());
        if (offset >= total) return new Result(List.of(), total, counts, snapshot.incomplete());

        // At most N notebook documents can precede this page. Only fetch the possible overlap.
        boolean withNotes = !notes.isEmpty() && (query.view() == View.ALL || query.view() == View.LONG_TERM);
        int overlap = withNotes ? (int) Math.min(notes.size(), offset) : 0;
        Stream<Entry> rows = mapper.selectEntries(scope, query, query.pageSize() + overlap, offset - overlap).stream()
                .map(JdbcMemoryInspector::entry);
        if (withNotes) {
            rows = Stream.concat(rows, notes.stream().map(JdbcMemoryInspector::notebookEntry))
                    .sorted(Comparator.comparing(Entry::updatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                    .skip(overlap)
                    .limit(query.pageSize());
        }
        return new Result(rows.toList(), total, counts, snapshot.incomplete());
    }

    private static Entry entry(EntryRow row) {
        return new Entry(
                row.getId(),
                row.getTier(),
                row.getRole(),
                row.getContent(),
                row.getSourceAppId(),
                row.getConversationId(),
                row.getFactKey(),
                row.getImportance(),
                row.getAccessCount(),
                toInstant(row.getLastAccessedAt()),
                toInstant(row.getCreatedAt()),
                toInstant(row.getUpdatedAt()),
                toInstant(row.getExpiresAt()),
                null,
                row.getIssue());
    }

    private static Entry notebookEntry(WorkspaceMemoryReader.Document doc) {
        return new Entry(
                "sdk:" + doc.appId() + ":" + doc.name(),
                "LONG_TERM",
                "SUMMARY",
                doc.content(),
                doc.appId(),
                null,
                null,
                null,
                null,
                null,
                null,
                doc.updatedAt(),
                null,
                doc.name(),
                null);
    }

    private WorkspaceMemoryReader.Snapshot notebooks(Scope scope, Query query) {
        if (workspace == null || query.conversationId() != null)
            return new WorkspaceMemoryReader.Snapshot(List.of(), false);
        var apps = mapper.selectSourceApps(scope, query, MAX_APPS + 1);
        var result =
                workspace.read(scope.tenantId(), query.ownerId(), apps.subList(0, Math.min(apps.size(), MAX_APPS)));
        return new WorkspaceMemoryReader.Snapshot(result.documents(), apps.size() > MAX_APPS || result.incomplete());
    }
}
