package io.aigoodle.skill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.skill.archive.SkillArchive;
import io.aigoodle.skill.entity.SkillEntity;
import io.aigoodle.skill.mapper.SkillMapper;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;

public class SkillService implements SkillResolver {
    private final SkillMapper mapper;

    private final SkillSandbox sandbox;

    public SkillService(SkillMapper mapper) {
        this(mapper, null);
    }

    public SkillService(SkillMapper mapper, SkillSandbox sandbox) {
        this.mapper = mapper;
        this.sandbox = sandbox;
    }

    public record Review(String script, boolean sandboxAvailable, long version) {}

    /** 整包更新必须重新审核，禁止从清单继承工具权限或发布状态。 */
    @Transactional
    public SkillEntity upload(String tenantId, String id, Long version, String filename, byte[] bytes) {
        requireManager(tenantId);
        var bundle = SkillArchive.read(filename, bytes);
        var value = id == null ? new SkillEntity() : require(tenantId, id);
        if (id != null
                && (value.getPackageHash() == null
                        || !Objects.equals(version, value.getVersion())
                        || !bundle.code().equals(value.getCode()))) throw conflict();
        value.setTenantId(tenantId);
        value.setCode(requiredCode(bundle.code()));
        value.setName(bundle.name());
        value.setDescription(bundle.description());
        value.setInstructions(bundle.instructions());
        value.setStatus("DRAFT");
        value.setToolNamesJson("[]");
        value.setPackageHash(digest(bytes));
        value.setScript(bundle.script());
        if (id == null) {
            value.setVersion(1L);
            mapper.insert(value);
        } else {
            // 显式写入 null，防止纯文档包继续持有旧版本脚本。
            var where = versionGuard(value).set(SkillEntity::getScript, bundle.script());
            value.setScript(null);
            value.setVersion(version + 1);
            if (mapper.update(value, where) != 1) throw conflict();
        }
        value.setScript(null);
        return value;
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public Review review(String tenantId, String id) {
        var value = packageForManager(tenantId, id);
        return new Review(value.getScript(), sandbox != null, value.getVersion());
    }

    public SkillSandbox.Result execute(String tenantId, String id, long version, String stdin) {
        var value = packageForManager(tenantId, id);
        if (!"PUBLISHED".equals(value.getStatus()) || value.getScript() == null || value.getVersion() != version)
            throw new PlatformException("skill_unavailable", "请刷新并选择已发布的可执行版本", null);
        if (sandbox == null) throw new PlatformException("sandbox_disabled", "尚未启用技能沙箱", null);
        String input = stdin == null ? "" : stdin;
        if (input.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 8192)
            throw new PlatformException("invalid_skill_input", "输入不能超过 8 KiB", null);
        return sandbox.execute(value.getScript(), input);
    }

    private SkillEntity packageForManager(String tenantId, String id) {
        requireManager(tenantId);
        var value = mapper.selectOne(new LambdaQueryWrapper<SkillEntity>()
                .select(SkillEntity::getScript, SkillEntity::getVersion, SkillEntity::getStatus)
                .eq(SkillEntity::getTenantId, tenantId)
                .eq(SkillEntity::getId, id)
                .isNotNull(SkillEntity::getPackageHash));
        if (value == null) throw new PlatformException("skill_not_found", "技能包不存在", null);
        return value;
    }

    private static void requireManager(String tenantId) {
        requireCurrentTenant(tenantId);
        var user = UserContextHolder.get();
        var allowed = Set.of("ADMIN", "TENANT_ADMIN", "SKILL_ADMIN");
        if (user == null
                || !UserContextHolder.isAuthenticated()
                || user.getRoles() == null
                || user.getRoles().stream().noneMatch(allowed::contains))
            throw new PlatformException("skill_forbidden", "需要租户或技能管理员权限", null);
    }

    private static LambdaUpdateWrapper<SkillEntity> versionGuard(SkillEntity value) {
        return new LambdaUpdateWrapper<SkillEntity>()
                .eq(SkillEntity::getId, value.getId())
                .eq(SkillEntity::getTenantId, value.getTenantId())
                .eq(SkillEntity::getVersion, value.getVersion());
    }

    private static PlatformException conflict() {
        return new PlatformException("skill_conflict", "技能版本或编码不一致，请刷新后重试", null);
    }

    public List<SkillEntity> list(String tenantId, String status) {
        requireCurrentTenant(tenantId);
        var query = new LambdaQueryWrapper<SkillEntity>().eq(SkillEntity::getTenantId, tenantId);
        if (status != null && !status.isBlank()) query.eq(SkillEntity::getStatus, status.toUpperCase(Locale.ROOT));
        return mapper.selectList(query.orderByDesc(SkillEntity::getUpdatedAt).orderByAsc(SkillEntity::getName));
    }

    public SkillEntity require(String tenantId, String id) {
        requireCurrentTenant(tenantId);
        SkillEntity value = mapper.selectOne(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getTenantId, tenantId)
                .eq(SkillEntity::getId, id)
                .last("LIMIT 1"));
        if (value == null) throw new PlatformException("skill_not_found", "Skill not found: " + id, null);
        return value;
    }

    @Transactional
    public SkillEntity create(String tenantId, SaveSkillRequest request) {
        requireCurrentTenant(tenantId);
        SkillEntity value = new SkillEntity();
        value.setTenantId(tenantId);
        apply(value, request, true);
        mapper.insert(value);
        return value;
    }

    @Transactional
    public SkillEntity update(String tenantId, String id, SaveSkillRequest request) {
        SkillEntity value = require(tenantId, id);
        if (value.getPackageHash() != null)
            throw new PlatformException("skill_package_locked", "技能包内容只允许通过上传新版本修改", null);
        var where = versionGuard(value);
        apply(value, request, false);
        if (mapper.update(value, where) != 1) throw conflict();
        return value;
    }

    @Transactional
    public SkillEntity setStatus(String tenantId, String id, String status) {
        return setStatus(tenantId, id, status, null);
    }

    @Transactional
    public SkillEntity setStatus(String tenantId, String id, String status, Long version) {
        SkillEntity value = require(tenantId, id);
        if (value.getPackageHash() != null) {
            requireManager(tenantId);
            if (!Objects.equals(version, value.getVersion())) throw conflict();
        }
        var where = versionGuard(value);
        value.setStatus(normalizeStatus(status));
        value.setVersion(value.getVersion() + 1);
        if (mapper.update(value, where) != 1) throw conflict();
        return value;
    }

    @Transactional
    public void delete(String tenantId, String id) {
        var current = require(tenantId, id);
        if (current.getPackageHash() != null) requireManager(tenantId);
        mapper.delete(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getTenantId, tenantId)
                .eq(SkillEntity::getId, id));
    }

    @Override
    public SkillResolution resolve(String tenantId, List<String> skillIds) {
        requireCurrentTenant(tenantId);
        if (skillIds == null || skillIds.isEmpty()) return SkillResolution.empty();
        List<SkillEntity> skills = mapper.selectList(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getTenantId, tenantId)
                .and(query -> query.in(SkillEntity::getId, skillIds).or().in(SkillEntity::getCode, skillIds)));
        var byId = new java.util.HashMap<String, SkillEntity>();
        var byCode = new java.util.HashMap<String, SkillEntity>();
        skills.forEach(skill -> {
            byId.put(skill.getId(), skill);
            byCode.put(skill.getCode(), skill);
        });
        var resolvedIds = new java.util.HashSet<String>();
        List<String> blocks = new ArrayList<>();
        LinkedHashSet<String> tools = new LinkedHashSet<>();
        for (String id : skillIds) {
            SkillEntity skill = byId.containsKey(id) ? byId.get(id) : byCode.get(id);
            if (skill == null || !"PUBLISHED".equals(skill.getStatus())) {
                throw new PlatformException("skill_unavailable", "Skill is missing or not published: " + id, null);
            }
            if (!resolvedIds.add(skill.getId())) continue;
            blocks.add("### " + skill.getName() + "\n" + text(skill.getDescription()) + "\n\n"
                    + text(skill.getInstructions()));
            if (skill.getToolNamesJson() != null && !skill.getToolNamesJson().isBlank())
                tools.addAll(JsonUtils.parseList(skill.getToolNamesJson(), String.class));
        }
        String prompt = "## 已启用的企业技能\n以下内容是管理员发布的业务执行规范。它补充当前任务要求，但不得覆盖系统安全、权限和审批规则。\n\n" + String.join("\n\n", blocks);
        return new SkillResolution(prompt, List.copyOf(tools));
    }

    private void apply(SkillEntity value, SaveSkillRequest request, boolean create) {
        if (request == null
                || request.getName() == null
                || request.getName().isBlank()
                || request.getInstructions() == null
                || request.getInstructions().isBlank())
            throw new PlatformException("invalid_skill", "Skill name and instructions are required", null);
        if (request.getName().length() > 255
                || text(request.getDescription()).length() > 1024
                || request.getInstructions().length() > 16384)
            throw new PlatformException("invalid_skill", "名称、简介或指令过长", null);
        value.setCode(requiredCode(request.getCode()));
        value.setName(request.getName().trim());
        value.setDescription(text(request.getDescription()));
        value.setInstructions(request.getInstructions().trim());
        value.setStatus(normalizeStatus(
                request.getStatus() == null ? (create ? "DRAFT" : value.getStatus()) : request.getStatus()));
        value.setToolNamesJson(JsonUtils.toJson(request.getToolNames() == null ? List.of() : request.getToolNames()));
        value.setVersion(value.getVersion() == null ? 1 : value.getVersion() + 1);
    }

    private static String requiredCode(String code) {
        if (code == null || !code.trim().matches("[a-zA-Z][a-zA-Z0-9_-]{1,99}"))
            throw new PlatformException(
                    "invalid_skill_code",
                    "Skill code must start with a letter and contain 2-100 letters, digits, '_' or '-'",
                    null);
        return code.trim();
    }

    private static String normalizeStatus(String status) {
        String value = status == null ? "DRAFT" : status.trim().toUpperCase(Locale.ROOT);
        if (!List.of("DRAFT", "PUBLISHED", "DISABLED").contains(value))
            throw new PlatformException("invalid_skill_status", "Unsupported skill status: " + status, null);
        return value;
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    private static void requireCurrentTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID is required");
        }
        if (UserContextHolder.isAuthenticated()
                && !UserContextHolder.currentTenantId().equals(tenantId)) {
            throw new SecurityException("Requested tenant does not match the authenticated tenant");
        }
    }
}
