package com.hmdp;

import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

public class RedissonTest2 {

    public static void main(String[] args) {
        // 1. 创建 Redisson 客户端（连接本地 Redis）
        Config config = new Config();
        config.useSingleServer().setAddress("redis://192.168.179.132:6379").setPassword("123456");
        RedissonClient redisson = Redisson.create(config);

        // 2. 获取一把可重入锁
        RLock lock = redisson.getLock("myLock");

        try {
            // 第一次加锁
            lock.lock(); // 成功获取锁
            System.out.println("第一次加锁成功");

            // 第二次加锁（同一个线程！）
            lock.lock(); // 不会阻塞！因为是可重入
            System.out.println("第二次加锁成功");

            // 做一些事情...
            Thread.sleep(1000);

        } catch (InterruptedException e) {
            e.printStackTrace();
        } finally {
            // 解锁两次！必须和加锁次数一致
            lock.unlock(); // 第一次解锁，计数减1 → 变成1
            lock.unlock(); // 第二次解锁，计数减到0 → 真正释放锁
            System.out.println("锁已完全释放");
        }

        redisson.shutdown();
    }
}
