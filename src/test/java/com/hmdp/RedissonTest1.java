package com.hmdp;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import java.util.concurrent.TimeUnit;/**
 * Redisson 联锁（MultiLock）演示。
 * 原版本是 @SpringBootTest 并注入 redissonClient2/redissonClient3，
 * 但容器中只有一个 RedissonClient Bean，该测试从未跑通过（NoSuchBeanDefinition）。
 * 现改为测试内自建三个客户端连同一 Redis，只演示联锁 API 语义。
 * 需要本地 Redis（REDIS_HOST/REDIS_PORT 可覆盖），按需手动启用。
 */
@Slf4j
@Disabled("联锁演示：需要本地 Redis，按需手动启用")
class RedissonTest1 {

    private RedissonClient redissonClient;
    private RedissonClient redissonClient2;
    private RedissonClient redissonClient3;

    private RLock lock;

    @BeforeEach
    void setUp() {
        // 每个客户端独立Config实例（Redisson会持有传入的Config，不建议多实例共用）
        redissonClient = createClient();
        redissonClient2 = createClient();
        redissonClient3 = createClient();

        RLock lock1 = redissonClient.getLock("order");
        RLock lock2 = redissonClient2.getLock("order");
        RLock lock3 = redissonClient3.getLock("order");

        //创建联锁 multiLock
        lock = redissonClient.getMultiLock(lock1, lock2, lock3);
    }

    private static RedissonClient createClient() {
        String address = "redis://" + System.getenv().getOrDefault("REDIS_HOST", "127.0.0.1")
                + ":" + System.getenv().getOrDefault("REDIS_PORT", "6379");
        Config config = new Config();
        config.useSingleServer().setAddress(address);
        return Redisson.create(config);
    }

    @AfterEach
    void tearDown() {
        redissonClient.shutdown();
        redissonClient2.shutdown();
        redissonClient3.shutdown();
    }

    @Test
    void method1() throws InterruptedException {
        // 尝试获取锁
        boolean isLock = lock.tryLock(1L, TimeUnit.SECONDS);
        if (!isLock) {
            log.error("获取锁失败 .... 1");
            return;
        }
        try {
            log.info("获取锁成功 .... 1");
            method2();
            log.info("开始执行业务 ... 1");
        } finally {
            log.warn("准备释放锁 .... 1");
            lock.unlock();
        }
    }

    void method2() {
        // 尝试获取锁
        boolean isLock = lock.tryLock();
        if (!isLock) {
            log.error("获取锁失败 .... 2");
            return;
        }
        try {
            log.info("获取锁成功 .... 2");
            log.info("开始执行业务 ... 2");
        } finally {
            log.warn("准备释放锁 .... 2");
            lock.unlock();
        }
    }
}
