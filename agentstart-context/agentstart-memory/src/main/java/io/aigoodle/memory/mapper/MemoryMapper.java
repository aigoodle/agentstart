package io.aigoodle.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.aigoodle.memory.MemoryQuery;
import io.aigoodle.memory.entity.MemoryEntity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MemoryMapper extends BaseMapper<MemoryEntity> {
    List<MemoryEntity> selectLexical(
            @Param("query") MemoryQuery query,
            @Param("now") LocalDateTime now,
            @Param("patterns") List<String> patterns,
            @Param("limit") int limit);

    List<MemoryEntity> selectVectorHits(
            @Param("query") MemoryQuery query, @Param("now") LocalDateTime now, @Param("ids") Collection<String> ids);

    List<MemoryEntity> selectRecent(
            @Param("query") MemoryQuery query, @Param("now") LocalDateTime now, @Param("limit") int limit);

    List<MemoryEntity> lockPendingIndexTasks(@Param("limit") int limit);

    int incrementAccess(
            @Param("tenantId") String tenantId,
            @Param("ids") Collection<String> ids,
            @Param("accessedAt") LocalDateTime accessedAt);
}
