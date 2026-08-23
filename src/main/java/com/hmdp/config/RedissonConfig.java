package com.hmdp.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 在 Spring 项目中配置并创建一个 Redisson 客户端，用来连接 Redis 服务器，方便后续操作 Redis（比如分布式锁、缓存等）
 */
@Configuration
public class RedissonConfig {

    @Value("${spring.data.redis.host}")
    private String host;

    @Value("${spring.data.redis.port}")
    private int port;

    @Value("${spring.data.redis.password:}")
    private String password;

    @Bean
    public RedissonClient redissonClient(){
        //1. 创建一个配置对象
        Config config = new Config();
        // 2. 告诉 Redisson：我要连的是单机 Redis，地址和密码是多少
        var singleServer = config.useSingleServer().setAddress("redis://" + host + ":" + port);
        if (password != null && !password.isBlank()) {
            singleServer.setPassword(password);
        }
        // 3. 根据配置，创建 Redisson 客户端对象
        return Redisson.create(config);
    }

}
