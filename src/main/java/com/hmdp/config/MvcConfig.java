package com.hmdp.config;

import com.hmdp.interceptor.AccessLimitInterceptor;
import com.hmdp.interceptor.AdminInterceptor;
import com.hmdp.utils.LoginInterceptor;
import com.hmdp.utils.RefreshTokenInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.annotation.Resource;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 拦截器配置类
 */
@Configuration // 告诉 Spring "这是一个配置类"，类似于 XML 配置文件的作用
public class MvcConfig implements WebMvcConfigurer { // 实现 Spring MVC 的配置接口，允许我们自定义 MVC 的行为（比如添加拦截器、配置静态资源等）

        // 注入Redis模版
        @Resource
        private StringRedisTemplate stringRedisTemplate;

        @Value("${app.security.admin-user-ids:}")
        private String adminUserIds;

        @Value("${app.security.trust-forwarded-for:false}")
        private boolean trustForwardedFor;

        /**
         * 重写拦截器配置方法,用来添加拦截器，拦截指定路径
         * 
         * @param interceptorRegistry
         */
        @Override
        public void addInterceptors(InterceptorRegistry interceptorRegistry) { // InterceptorRegistry: 拦截器注册器，用来添加和管理拦截器

                // 配置 Token 刷新拦截器（先执行）
                interceptorRegistry
                                .addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate))
                                .addPathPatterns("/**").order(0); // 拦截所有路径

                // 拦截需要登录才能访问的接口（比如下单、收藏、评论等）
                interceptorRegistry
                                .addInterceptor(new LoginInterceptor())
                                .excludePathPatterns(
                                                "/shop/*",
                                                "/shop/of/type",
                                                "/shop/of/name",
                                                "/voucher/list/*",
                                                "/shop-type/**", // 查询店铺类型（游客也能看
                                                "/blog/hot", // 热门博客
                                                "/user/code", // 发送验证码
                                                "/user/login" // 用户登录
                                ).order(1); // 设置执行顺序为 1（数字越大越晚执行）

                interceptorRegistry
                                .addInterceptor(new AdminInterceptor(parseAdminUserIds()))
                                .addPathPatterns("/**").order(2);

                // 配置接口访问限流拦截器（最后执行：用户信息和登录状态此时都已就绪）
                interceptorRegistry
                                .addInterceptor(new AccessLimitInterceptor(stringRedisTemplate, trustForwardedFor))
                                .addPathPatterns("/**").order(3);

        }

        private Set<Long> parseAdminUserIds() {
                if (adminUserIds == null || adminUserIds.isBlank()) {
                        return Collections.emptySet();
                }
                return Arrays.stream(adminUserIds.split(","))
                                .map(String::trim)
                                .filter(value -> !value.isEmpty())
                                .map(Long::valueOf)
                                .collect(Collectors.toUnmodifiableSet());
        }

}
