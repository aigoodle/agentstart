package io.aigoodle.completion.service;

import io.aigoodle.agent.entity.AppConversationEntity;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.completion.support.AppAccessResolver;
import io.aigoodle.memory.MemoryItem;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.memory.MemoryRole;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** Provides the console-oriented conversation and message history read model. */
@Service
public class ConversationHistoryService {

    private final ObjectProvider<AppConversationService> conversationServices;
    private final ObjectProvider<MemoryManager> memoryManagers;
    private final ObjectProvider<ChatArtifactService> chatArtifacts;
    private final ObjectProvider<io.aigoodle.workflow.service.WorkflowService> workflows;

    public ConversationHistoryService(
            ObjectProvider<AppConversationService> conversationServices, ObjectProvider<MemoryManager> memoryManagers) {
        this(conversationServices, memoryManagers, null);
    }

    public ConversationHistoryService(ObjectProvider<AppConversationService> conversationServices,
            ObjectProvider<MemoryManager> memoryManagers, ObjectProvider<io.aigoodle.workflow.service.WorkflowService> workflows) {
        this(conversationServices, memoryManagers, workflows, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    ConversationHistoryService(ObjectProvider<AppConversationService> conversationServices,
            ObjectProvider<MemoryManager> memoryManagers, ObjectProvider<io.aigoodle.workflow.service.WorkflowService> workflows,
            ObjectProvider<ChatArtifactService> chatArtifacts) {
        this.chatArtifacts = chatArtifacts;
        this.conversationServices = conversationServices;
        this.memoryManagers = memoryManagers;
        this.workflows = workflows;
    }

    public List<Map<String, Object>> conversations(String tenantId, String appId, int limit) {
        AppConversationService conversationService = conversationServices.getIfAvailable();
        if (conversationService == null) {
            return List.of();
        }
        MemoryManager memory = memoryManagers.getIfAvailable();
        return conversationService.listByApp(tenantId, appId).stream()
                .limit(limit)
                .map(conversation -> toConversationView(conversation, memory))
                .toList();
    }

    public List<Map<String, Object>> messages(String tenantId, String appId, String conversationId, int limit) {
        AppConversationService conversationService = conversationServices.getIfAvailable();
        if (conversationService == null) return List.of();
        AppConversationEntity conversation = conversationService.require(tenantId, appId, conversationId);
        MemoryManager memory = memoryManagers.getIfAvailable();
        if (memory == null) {
            return List.of();
        }
        List<Map<String, Object>> messages = appHistory(conversation, memory, limit).stream()
                .map(ConversationHistoryService::toMessageView).toList();
        if (workflows == null || workflows.getIfAvailable() == null) return messages;
        // Legacy transcripts without execution ids remain authoritative; never duplicate them.
        if (messages.stream().anyMatch(message -> message.get("runId") == null)) return messages;
        java.util.Set<Object> recordedRuns = messages.stream().map(message -> message.get("runId"))
                .collect(java.util.stream.Collectors.toSet());
        var missingRuns = workflows.getIfAvailable().conversationRuns(tenantId, appId, conversationId).stream()
                .filter(run -> !recordedRuns.contains(run.getId()))
                .filter(run -> conversation.getCreatedAt() == null || run.getCreatedAt() == null
                        || !run.getCreatedAt().isBefore(conversation.getCreatedAt()))
                .toList();
        if (missingRuns.isEmpty()) return messages;
        String owner = UserContextHolder.currentUserId();
        var files = chatArtifacts == null ? null : chatArtifacts.getIfAvailable();
        Map<String, String> compact = files == null || owner == null || owner.isBlank() ? Map.of()
                : files.replies(new ChatArtifactService.Scope(tenantId, owner, appId, conversationId),
                        missingRuns.stream().map(run -> run.getId()).toList());
        List<Map<String, Object>> combined = new java.util.ArrayList<>(
                WorkflowHistoryRecovery.messages(missingRuns, appId, limit, compact));
        combined.addAll(messages);
        combined.sort(java.util.Comparator.comparing(message -> String.valueOf(message.get("createdAt"))));
        return combined.stream().skip(Math.max(0, combined.size() - limit)).toList();
    }

    public void delete(String tenantId, String appId, String conversationId) {
        AppConversationService conversationService = conversationServices.getIfAvailable();
        if (conversationService == null) {
            throw new io.aigoodle.common.exception.PlatformException(
                    "conversation_history_unavailable", "Conversation history service is not enabled", null);
        }
        conversationService.delete(tenantId, appId, conversationId);
    }

    private Map<String, Object> toConversationView(AppConversationEntity conversation, MemoryManager memory) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("conversationId", conversation.getId());
        view.put("name", conversation.getName());
        view.put("userId", userIdOf(conversation));
        view.put("firstMessage", firstMessageOf(conversation, memory));
        view.put("updatedAt", formatDateTime(conversation.getUpdatedAt(), conversation.getCreatedAt()));
        view.put("pinned", Boolean.TRUE.equals(conversation.getPinned()));
        return view;
    }

    private static Map<String, Object> toMessageView(MemoryItem message) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("role", message.role() == null ? null : message.role().name());
        view.put("content", message.content());
        view.put("submission", message.metadata().get("submission"));
        String data = message.metadata().get("data");
        if (data != null && data.length() <= 100000) {
            try { view.put("data", io.aigoodle.common.util.JsonUtils.parseMap(data)); }
            catch (RuntimeException invalidData) { /* Legacy text remains readable. */ }
        }
        view.put("id", message.id());
        view.put("runId", message.metadata().get("runId"));
        view.put("updatedAt", message.updatedAt());
        view.put("lastAccessedAt", message.lastAccessedAt());
        view.put("expiresAt", message.expiresAt());
        view.put("sourceAppId", message.metadata().get("sourceAppId"));
        view.put(
                "createdAt",
                message.createdAt() == null ? null : message.createdAt().toString());
        return view;
    }

    private static List<MemoryItem> appHistory(AppConversationEntity conversation, MemoryManager memory, int limit) {
        // Console access has already been checked against the app and conversation.
        // A transcript belongs to that app, independently of the operator viewing it.
        return memory.recall(new io.aigoodle.memory.MemoryQuery(
                        conversation.getTenantId(), null, conversation.getId(), null,
                        java.util.Set.of(io.aigoodle.memory.MemoryTier.CONVERSATION), limit, null,
                        conversation.getAppId()))
                .stream().sorted(java.util.Comparator.comparing(MemoryItem::createdAt)).toList();
    }

    private String firstMessageOf(AppConversationEntity conversation, MemoryManager memory) {
        if (conversation.getSummary() != null && !conversation.getSummary().isBlank()) {
            return conversation.getSummary();
        }
        if (memory == null) {
            return conversation.getName();
        }
        try {
            return appHistory(conversation, memory, 500).stream()
                    .filter(message -> message.role() == MemoryRole.USER)
                    .map(MemoryItem::content)
                    .findFirst()
                    .orElse(conversation.getName());
        } catch (RuntimeException memoryFailure) {
            return conversation.getName();
        }
    }

    private static String userIdOf(AppConversationEntity conversation) {
        String endUserId = AppAccessResolver.trimToNull(conversation.getFromEndUserId());
        return endUserId != null ? endUserId : AppAccessResolver.trimToNull(conversation.getFromAccountId());
    }

    private static String formatDateTime(LocalDateTime updatedAt, LocalDateTime createdAt) {
        LocalDateTime effectiveTime = updatedAt != null ? updatedAt : createdAt;
        return effectiveTime == null ? null : effectiveTime.toString();
    }
}
