package io.aigoodle.memory.mapper;

import io.aigoodle.memory.MemoryInspector.Query;
import io.aigoodle.memory.MemoryInspector.View;
import io.aigoodle.memory.entity.MemoryEntity;
import java.time.LocalDateTime;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** Read-only projections for the console. These queries never reinforce recall. */
@Mapper
public interface MemoryInspectionMapper {
    record Scope(String tenantId, LocalDateTime now, String pattern) {}

    record OwnerRow(String ownerId, long conversations, LocalDateTime updatedAt) {}

    record TierCount(View tier, long total, long flagged) {}

    @Getter
    @Setter
    class EntryRow extends MemoryEntity {
        private String issue;
    }

    long countOwners(@Param("scope") Scope scope);

    List<OwnerRow> selectOwners(@Param("scope") Scope scope, @Param("limit") int limit, @Param("offset") long offset);

    List<String> selectSourceApps(@Param("scope") Scope scope, @Param("query") Query query, @Param("limit") int limit);

    List<TierCount> countByTier(@Param("scope") Scope scope, @Param("query") Query query);

    List<EntryRow> selectEntries(
            @Param("scope") Scope scope,
            @Param("query") Query query,
            @Param("limit") int limit,
            @Param("offset") long offset);
}
