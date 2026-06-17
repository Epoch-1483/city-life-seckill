package com.hmdp.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 在 Spring 项目中配置并创建一个 Redisson 客户端，用来连接 Redis 服务器，方便后续操作 Redis（比如分布式锁、缓存等）
 */
@Configuration
public class RedissonConfig {

    @Bean
    public RedissonClient redissonClient(){
        //1. 创建一个配置对象
        Config config = new Config();
        // 2. 告诉 Redisson：我要连的是单机 Redis，地址和密码是多少
        config.useSingleServer().setAddress("redis://192.168.179.136:6379").setPassword("123456");
        // 3. 根据配置，创建 Redisson 客户端对象
        return Redisson.create(config);
    }

    @Bean
    public RedissonClient redissonClient2(){
        //1. 创建一个配置对象
        Config config = new Config();
        // 2. 告诉 Redisson：我要连的是单机 Redis，地址和密码是多少
        config.useSingleServer().setAddress("redis://192.168.179.136:6380").setPassword("123456");
        // 3. 根据配置，创建 Redisson 客户端对象
        return Redisson.create(config);
    }

    @Bean
    public RedissonClient redissonClient3(){
        //1. 创建一个配置对象
        Config config = new Config();
        // 2. 告诉 Redisson：我要连的是单机 Redis，地址和密码是多少
        config.useSingleServer().setAddress("redis://192.168.179.136:6381").setPassword("123456");
        // 3. 根据配置，创建 Redisson 客户端对象
        return Redisson.create(config);
    }
}
