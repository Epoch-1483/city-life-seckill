package com.hmdp.interceptor;

import com.hmdp.annotation.AccessLimit;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.UserHolder;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import redis.embedded.RedisServer;

/**
 * AccessLimitInterceptor 集成测试
 * 用嵌入式 Redis（真实 redis-server 进程）跑真实的 Lua 滑动窗口脚本，
 * 验证「限流放行 / 超限拦截 / 无注解放行 / 窗口过期后重新放行」四种行为。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccessLimitInterceptorTest {

    private static final int REDIS_PORT = 6389;

    private RedisServer redisServer;
    private StringRedisTemplate stringRedisTemplate;
    private AccessLimitInterceptor interceptor;

    /** 一个带 @AccessLimit 注解的“假”Controller，仅用于构造 HandlerMethod */
    static class DummyController {
        @AccessLimit(count = 3, window = 60)
        public void limited() {}

        @AccessLimit(count = 2, window = 1)
        public void smallWindow() {}

        public void noLimit() {}
    }

    @BeforeAll
    void startRedis() throws Exception {
        redisServer = new RedisServer(REDIS_PORT);
        redisServer.start();
    }

    @AfterAll
    void stopRedis() throws Exception {
        if (redisServer != null && redisServer.isActive()) {
            redisServer.stop();
        }
    }

    @BeforeEach
    void setUp() {
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration();
        cfg.setHostName("localhost");
        cfg.setPort(REDIS_PORT);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(cfg);
        factory.afterPropertiesSet();
        stringRedisTemplate = new StringRedisTemplate(factory);
        stringRedisTemplate.afterPropertiesSet();

        // 清空数据，保证每个用例从干净状态开始
        stringRedisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();

        // 测试环境不走反向代理，关闭X-Forwarded-For信任（直连场景按remoteAddr限流）
        interceptor = new AccessLimitInterceptor(stringRedisTemplate, false);

        // 模拟 RefreshTokenInterceptor 已经把登录用户放进 ThreadLocal
        UserDTO user = new UserDTO();
        user.setId(1L);
        UserHolder.saveUser(user);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private boolean hit(String method, String uri, String controllerMethod) throws Exception {
        HandlerMethod hm = new HandlerMethod(new DummyController(), DummyController.class.getMethod(controllerMethod));
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        return interceptor.preHandle(request, response, hm);
    }

    @Test
    void allowUpToLimitThenBlock() throws Exception {
        // count=3：前 3 次放行，第 4 次应被拦截（429）
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "limited"));
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "limited"));
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "limited"));

        MockHttpServletResponse resp = new MockHttpServletResponse();
        HandlerMethod hm = new HandlerMethod(new DummyController(), DummyController.class.getMethod("limited"));
        boolean fourth = interceptor.preHandle(new MockHttpServletRequest("PUT", "/blog/like/1"), resp, hm);

        Assertions.assertFalse(fourth, "第 4 次请求应当被拦截");
        Assertions.assertEquals(429, resp.getStatus(), "超限应返回 HTTP 429");
    }

    @Test
    void noAnnotationPassesThrough() throws Exception {
        // 没有 @AccessLimit 的方法应直接放行，不做任何限流
        Assertions.assertTrue(hit("GET", "/blog/hot", "noLimit"));
    }

    @Test
    void windowExpiryResetsLimit() throws Exception {
        // count=2, window=1s：先打满 2 次（放行），第 3 次拦截
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "smallWindow"));
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "smallWindow"));

        MockHttpServletResponse blocked = new MockHttpServletResponse();
        HandlerMethod hm = new HandlerMethod(new DummyController(), DummyController.class.getMethod("smallWindow"));
        Assertions.assertFalse(
                interceptor.preHandle(new MockHttpServletRequest("PUT", "/blog/like/1"), blocked, hm),
                "窗口内第 3 次应被拦截");
        Assertions.assertEquals(429, blocked.getStatus());

        // 睡眠超过窗口（1 秒）后，旧记录被 ZREMRANGEBYSCORE 清理，重新放行
        Thread.sleep(1100);
        Assertions.assertTrue(hit("PUT", "/blog/like/1", "smallWindow"),
                "窗口过期后，新的请求应当被放行");
    }
}
