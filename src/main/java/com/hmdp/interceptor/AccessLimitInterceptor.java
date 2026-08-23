package com.hmdp.interceptor;

import com.hmdp.annotation.AccessLimit;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.util.Collections;
import java.util.List;

/**
 * 接口访问限流拦截器
 * 配合 {@link AccessLimit} 注解使用：在方法上标注后，本拦截器会用
 * Redis ZSet + Lua 脚本（access_limit.lua）做「滑动窗口」限流。
 *
 * 执行顺序：排在 LoginInterceptor 之后（order 更大），
 * 此时 RefreshTokenInterceptor 已把用户信息放进 UserHolder，登录校验也已通过。
 */
public class AccessLimitInterceptor implements HandlerInterceptor {

    // 同样通过构造器注入，因为这个对象是在 MvcConfig 里 new 出来的，无法用 @Resource
    private final StringRedisTemplate stringRedisTemplate;

    // 是否信任X-Forwarded-For：仅当流量全部经过可信反向代理时开启，
    // 否则客户端可伪造该头换IP绕过限流
    private final boolean trustForwardedFor;

    // 预加载 Lua 滑动窗口脚本（结果类型用 Long：返回当前窗口内的请求数）
    private final RedisScript<Long> script;

    public AccessLimitInterceptor(StringRedisTemplate stringRedisTemplate, boolean trustForwardedFor) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.trustForwardedFor = trustForwardedFor;
        DefaultRedisScript<Long> redisScript = new DefaultRedisScript<>();
        redisScript.setScriptSource(new ResourceScriptSource(new ClassPathResource("access_limit.lua")));
        redisScript.setResultType(Long.class);
        this.script = redisScript;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 1. 只处理标注了 @AccessLimit 的接口方法（资源请求、静态资源等直接放行）
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        HandlerMethod handlerMethod = (HandlerMethod) handler;
        AccessLimit annotation = handlerMethod.getMethodAnnotation(AccessLimit.class);
        if (annotation == null) {
            return true;
        }

        // 2. 限流身份：登录用户按用户维度，未登录按IP维度兜底
        //（否则发送验证码等登录前的接口即使标注了 @AccessLimit 也不会生效）
        UserDTO user = UserHolder.getUser();
        String identity = user != null ? "u:" + user.getId() : "ip:" + clientIp(request);

        // 3. 构造限流 key：按「身份 + 接口(方法+URI)」维度隔离
        String limitKey = RedisConstants.ACCESS_LIMIT_KEY
                + identity + ":"
                + request.getMethod() + request.getRequestURI();

        // 4. 执行 Lua 滑动窗口脚本，拿回当前窗口内的请求次数
        Long currentCount = stringRedisTemplate.execute(
                script,
                Collections.singletonList(limitKey),
                String.valueOf(annotation.window()), // ARGV[1] = 窗口大小（秒）
                String.valueOf(annotation.count())   // ARGV[2] = 最大允许次数
        );

        // 5. 超过阈值则拦截，返回 429 + JSON 提示
        if (currentCount != null && currentCount > annotation.count()) {
            response.setStatus(429); // HTTP 429 Too Many Requests
            response.setContentType("application/json;charset=UTF-8");
            PrintWriter writer = response.getWriter();
            writer.write("{\"success\":false,\"errorMsg\":\"" + annotation.message() + "\"}");
            writer.flush();
            return false;
        }

        // 6. 未超限，放行
        return true;
    }

    /**
     * 客户端IP。默认只信socket对端地址；仅当部署在可信反向代理之后
     * （通过 app.security.trust-forwarded-for 开启）才解析X-Forwarded-For
     */
    private String clientIp(HttpServletRequest request) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
    }
}
