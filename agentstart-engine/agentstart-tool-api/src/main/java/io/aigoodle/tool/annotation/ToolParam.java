package io.aigoodle.tool.annotation;

@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
@java.lang.annotation.Target(java.lang.annotation.ElementType.PARAMETER)
public @interface ToolParam {
    String name() default "";

    String description() default "";

    boolean required() default true;
}
