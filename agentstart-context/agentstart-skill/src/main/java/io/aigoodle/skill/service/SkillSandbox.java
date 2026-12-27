package io.aigoodle.skill.service;

/** 隔离执行端口。调用方只能传入已审核源码和标准输入，不能指定镜像或命令。 */
@FunctionalInterface
public interface SkillSandbox {
    record Result(String stdout, String stderr, boolean success) {}

    Result execute(String script, String stdin);
}
