package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static com.hmdp.utils.RedisConstants.*;

@Slf4j
@Component
public class CacheClient {

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;

    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock_cache.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;

    public CacheClient(StringRedisTemplate stringRedisTemplate){
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void set(String key, Object value, Long time, TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }
    /**
     * 逻辑过期解决缓存击穿问题
     */
    public void setWithLogicalExpire(String key, Object value,Long time,TimeUnit unit){
        //设置逻辑过期
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));
        //写入Redis
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(redisData));
    }

    /**
     * 缓存穿透解决缓存穿透问题
     */
    public <R,ID> R queryWithPassThrough(String keyPrefix, ID id, Class<R> type, Function<ID,R> dbFallback,Long time,TimeUnit unit){
        String key = keyPrefix + id;
        //1.从Redis中查询数据
        String json = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isNotBlank(json)){
            //3.存在直接返回
            //FIXME 注意：这里需要对返回的结果把JSON格式的字符串类型变为对象
            return JSONUtil.toBean(json, type);
        }
        //判断命中的是否是空值
        if (json != null){
            //返回一个错误信息
            return null;
        }
        //4.不存在，根据id在数据库中查询信息
        R r = dbFallback.apply(id);
        //5.如果数据库中也不存在，直接返回错误
        if (r == null){
            //将空值写入Redis
            stringRedisTemplate.opsForValue().set(key,"",CACHE_NULL_TTL,TimeUnit.MINUTES);
            //返回错误信息
            return null;
        }

        //6.在数据库中存在的话，就将其写入Redis中
        this.set(key,r,time,unit);
        //7.最后返回
        return r;
    }

    private final ThreadPoolExecutor cacheRebuildExecutor = new ThreadPoolExecutor(
            4, 10, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100),
            new ThreadPoolExecutor.CallerRunsPolicy());

    @PreDestroy
    public void destroy() {
        cacheRebuildExecutor.shutdownNow();
    }
    public <R,ID> R queryWithLogicalExpire(String keyPrefix,ID id,Class<R> type,Function<ID,R> dbFallback,Long time,TimeUnit unit){
        String key = keyPrefix + id;
        //1.从Redis中查询数据
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isBlank(shopJSON)){
            R loaded = dbFallback.apply(id);
            if (loaded == null) {
                stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            this.setWithLogicalExpire(key, loaded, time, unit);
            return loaded;
        }

        //4.命中，需要先把JSON反序列化为对象
        RedisData redisData = JSONUtil.toBean(shopJSON, RedisData.class);
        R r = JSONUtil.toBean((JSONObject) redisData.getData(),type);
        LocalDateTime expireTime = redisData.getExpireTime();

        //5.判断是否过期
        if (expireTime.isAfter(LocalDateTime.now())){
            //5.1未过期，直接返回店铺信息
            return r;
        }
        //5.2已过期，需要缓存重建
        //6.缓存重建
        //6.1获取互斥锁
        String lockKey = LOCK_SHOP_KEY + id;
        String lockToken = tryLock(lockKey);
        //6.2判断是否获取锁成功
        if (lockToken != null){
            // 6.2.1 DoubleCheck：拿到锁后重读缓存，若其他线程已完成重建则直接返回，避免重复重建
            String rechecked = stringRedisTemplate.opsForValue().get(key);
            if (StrUtil.isNotBlank(rechecked)) {
                RedisData recheckedData = JSONUtil.toBean(rechecked, RedisData.class);
                if (recheckedData.getExpireTime() != null && recheckedData.getExpireTime().isAfter(LocalDateTime.now())) {
                    unlock(lockKey, lockToken);
                    return r;
                }
            }
            // 6.3成功，开启独立线程，实现缓存重建
            cacheRebuildExecutor.submit(() ->{

                try {
                    //重建缓存
                    //查询数据库
                    R r1 = dbFallback.apply(id);
                    //写入Redis
                    this.setWithLogicalExpire(key,r1,time,unit);
                } catch (Exception e) {
                    log.error("缓存重建失败，key: {}", key, e);
                } finally {
                    //释放锁
                    unlock(lockKey, lockToken);
                }

            });
        }
        //6.4返回过期的商铺信息
        return r;
    }

    /**
     * 获取锁
     * @param key
     * @return
     */
    private String tryLock(String key){
        String token = UUID.randomUUID().toString();
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, token, LOCK_SHOP_TTL, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag) ? token : null;
    }

    /**
     * 释放锁
     * @param key
     */
    private void unlock(String key, String token){
        stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(key), token);
    }


}
