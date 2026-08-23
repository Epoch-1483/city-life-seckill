package com.hmdp.utils;

import cn.hutool.core.lang.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import jakarta.annotation.Resource;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

public class SimpleRedisLock implements ILock{

    private String name;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public SimpleRedisLock(String name, StringRedisTemplate stringRedisTemplate) {
        this.name = name;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    private static final String KEY_PREFIX = "lock";
    private static final String ID_PREFIX = UUID.randomUUID().toString(true) + "-";

    //定义 Lua 脚本对象
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;
    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }

    @Override
    public boolean tryLock(long timeoutSec) {
        //获取线程标示
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        //获取锁
        Boolean success = stringRedisTemplate.opsForValue()
                .setIfAbsent(KEY_PREFIX + name,threadId + "",timeoutSec,TimeUnit.SECONDS); //只有当 Redis 里没有这个 key 的时候，才设置它；如果已经有，就不动它
        return Boolean.TRUE.equals(success);

    }

    //解锁方法
    @Override
    public void unlock() {
        //调用lua脚本
        //execute(RedisScript<?> script, List<K> keys, Object... args)
        stringRedisTemplate.execute(
                UNLOCK_SCRIPT,
                Collections.singletonList(KEY_PREFIX + name), //把一个单独的对象包装成一个 List，这个 List 只能读，不能改，且长度固定为 1
                ID_PREFIX + Thread.currentThread().getId()
        );


        /*//获取线程标示
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        //获取锁中表示
        String id = stringRedisTemplate.opsForValue().get(KEY_PREFIX + name);
        //判断是否一致
        if (threadId.equals(id)){ // == 比较的是引用（内存地址），而 equals 比较的是内容
            //释放锁
            stringRedisTemplate.delete(KEY_PREFIX + name);
        }*/

    }
}
