package com.hmdp;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import redis.embedded.RedisServer;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * seckill.lua 行为测试（嵌入式 Redis，真实执行脚本）。
 * 时间校验移入 Lua 后，这里覆盖全部返回码：
 * 未上架(6) / 已上架未预热(5) / 未开始(3) / 已结束(4) / 库存不足(1) /
 * 重复下单(2) / 无时间限制放行 / 正常下单(0)及其副作用。
 * 时间边界一律以 Redis 服务端时间为基准构造，与脚本内的 TIME 判断保持同一时钟。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SeckillLuaTest {

    private static final int REDIS_PORT = 6390;

    private static final DefaultRedisScript<Long> SECKILL_SCRIPT = new DefaultRedisScript<>();

    static {
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    private RedisServer redisServer;
    private StringRedisTemplate redis;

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
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration("localhost", REDIS_PORT);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(cfg);
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    /** 与 Lua 相同的时间基准：Redis 服务端时间（epoch 毫秒） */
    private long redisNowMs() {
        Long nowMs = redis.getConnectionFactory().getConnection().serverCommands().time(TimeUnit.MILLISECONDS);
        return nowMs == null ? 0 : nowMs;
    }

    /** 偏移量传 Long.MIN_VALUE 表示该时间不限（写入空串，脚本跳过校验） */
    private void warmUpInfo(String voucherId, long beginOffsetMs, long endOffsetMs) {
        long now = redisNowMs();
        Map<String, String> info = new HashMap<>();
        info.put("beginTime", beginOffsetMs == Long.MIN_VALUE ? "" : String.valueOf(now + beginOffsetMs));
        info.put("endTime", endOffsetMs == Long.MIN_VALUE ? "" : String.valueOf(now + endOffsetMs));
        redis.<String, String>opsForHash().putAll("seckill:info:" + voucherId, info);
    }

    private long exec(String voucherId, String userId, String orderId) {
        Long result = redis.execute(SECKILL_SCRIPT, Collections.emptyList(), voucherId, userId, orderId);
        return result == null ? -1 : result;
    }

    /** 嵌入式 Redis 若低于 5.0 不支持 XADD，会触发写 Stream 的用例整体跳过 */
    private boolean streamSupported() {
        try {
            redis.opsForStream().add("probe:stream", Map.of("k", "v"));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void notOnSale_returns6() {
        Assertions.assertEquals(6, exec("1", "100", "1001"),
                "无库存key且无活动信息，应视为优惠券不存在");
    }

    @Test
    void onSaleInfoMissing_returns5_andKeepsStock() {
        redis.opsForValue().set("seckill:stock:1", "10");
        Assertions.assertEquals(5, exec("1", "100", "1001"),
                "已上架但活动信息缺失，应返回5要求应用回源预热");
        Assertions.assertEquals("10", redis.opsForValue().get("seckill:stock:1"),
                "预热前不得扣减库存");
    }

    @Test
    void beforeBegin_returns3_andKeepsStock() {
        redis.opsForValue().set("seckill:stock:1", "10");
        warmUpInfo("1", 60_000, 120_000);
        Assertions.assertEquals(3, exec("1", "100", "1001"), "活动未开始应返回3");
        Assertions.assertEquals("10", redis.opsForValue().get("seckill:stock:1"),
                "未开始不得扣减库存");
    }

    @Test
    void afterEnd_returns4() {
        redis.opsForValue().set("seckill:stock:1", "10");
        warmUpInfo("1", -120_000, -60_000);
        Assertions.assertEquals(4, exec("1", "100", "1001"), "活动已结束应返回4");
        Assertions.assertEquals("10", redis.opsForValue().get("seckill:stock:1"),
                "已结束不得扣减库存");
    }

    @Test
    void stockExhausted_returns1() {
        redis.opsForValue().set("seckill:stock:1", "0");
        warmUpInfo("1", -60_000, 60_000);
        Assertions.assertEquals(1, exec("1", "100", "1001"), "库存不足应返回1");
    }

    @Test
    void openEnded_seckillSucceeds() {
        Assumptions.assumeTrue(streamSupported(), "嵌入式Redis不支持XADD，跳过");
        redis.opsForValue().set("seckill:stock:1", "10");
        warmUpInfo("1", Long.MIN_VALUE, Long.MIN_VALUE);
        Assertions.assertEquals(0, exec("1", "100", "1001"),
                "无时间限制的活动应放行");
    }

    @Test
    void seckillSucceeds_withSideEffects() {
        Assumptions.assumeTrue(streamSupported(), "嵌入式Redis不支持XADD，跳过");
        redis.opsForValue().set("seckill:stock:1", "10");
        warmUpInfo("1", -60_000, 60_000);
        Assertions.assertEquals(0, exec("1", "100", "1001"), "进行中的活动应下单成功");
        Assertions.assertEquals("9", redis.opsForValue().get("seckill:stock:1"),
                "下单后库存应减1");
        Assertions.assertEquals(Boolean.TRUE, redis.opsForSet().isMember("seckill:order:1", "100"),
                "下单用户应进入已购集合");
        Assertions.assertEquals(1L, redis.opsForStream().size("stream.orders"),
                "订单消息应写入stream.orders");
    }

    @Test
    void duplicateOrder_returns2() {
        Assumptions.assumeTrue(streamSupported(), "嵌入式Redis不支持XADD，跳过");
        redis.opsForValue().set("seckill:stock:1", "10");
        warmUpInfo("1", -60_000, 60_000);
        exec("1", "100", "1001");
        Assertions.assertEquals(2, exec("1", "100", "1002"), "同一用户重复下单应返回2");
        Assertions.assertEquals("9", redis.opsForValue().get("seckill:stock:1"),
                "重复下单不得再次扣减库存");
    }
}
