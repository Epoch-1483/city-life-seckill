package com.hmdp.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口访问限流注解
 * 基于 Redis ZSet + Lua 实现「滑动窗口」限流，由 {@code AccessLimitInterceptor} 拦截生效。
 *
 * 使用方式：在 Controller 的方法上标注即可，例如
 * <pre>
 *     @AccessLimit(count = 100, window = 60)
 *     @PutMapping("/like/{id}")
 *     public Result likeBlog(@PathVariable("id") Long id) { ... }
 * </pre>
 */
@Target(ElementType.METHOD)       // 只能标注在方法上
@Retention(RetentionPolicy.RUNTIME) // 运行时保留，拦截器才能通过反射读到
public @interface AccessLimit {

    /** 时间窗口内允许的最大请求次数（默认 100） */
    int count() default 100;

    /** 时间窗口大小，单位：秒（默认 60） */
    int window() default 60;

    /** 超限时的提示信息 */
    String message() default "操作过于频繁，请稍后再试";
}
