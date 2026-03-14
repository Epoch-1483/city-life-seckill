package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisData;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author DriftBoat
 * @since 2026-03-12
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private CacheClient cacheClient;

    /**
     *
     * @param id
     * @return
     */
    @Override
    public Result queryById(Long id) {
        //解决缓存穿透
        //Shop shop = cacheClient.queryWithPassThrough(CACHE_SHOP_KEY,id,Shop.class,id2 -> getById(id2),CACHE_SHOP_TTL,TimeUnit.MINUTES);
        //Shop shop = cacheClient.queryWithPassThrough(CACHE_SHOP_KEY,id,Shop.class,this::getById,CACHE_SHOP_TTL,TimeUnit.MINUTES);

        //互斥锁解决缓存击穿
        /*Shop shop = queryWithMutex(id);
        if (shop == null){
            return Result.fail("店铺不存在");
        }*/

        //使用逻辑过期解决缓存击穿
        Shop shop = cacheClient
                .queryWithLogicalExpire(CACHE_SHOP_KEY, id ,Shop.class ,this::getById ,20L ,TimeUnit.SECONDS);

        if (shop == null){
            return Result.fail("店铺不存在");
        }
        //返回
        return Result.ok(shop);
    }

    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    /*public Shop queryWithLogicalExpire(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis中查询数据
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isBlank(shopJSON)){
            //3.存在直接返回
            return null;
        }

        //4.命中，需要先把JSON反序列化为对象
        RedisData redisData = JSONUtil.toBean(shopJSON, RedisData.class);
        JSONObject data = (JSONObject) redisData.getData();
        Shop shop = JSONUtil.toBean(data, Shop.class);
        LocalDateTime expireTime = redisData.getExpireTime();

        //5.判断是否过期
        if (expireTime.isAfter(LocalDateTime.now())){
            //5.1未过期，直接返回店铺信息
            return shop;
        }
        //5.2已过期，需要缓存重建
        //6.缓存重建
        //6.1获取互斥锁
        String lockKey = LOCK_SHOP_KEY + id;
        boolean isLock = tryLock(lockKey);
        //6.2判断是否获取锁成功
        if (isLock){
            // 6.3成功，开启独立线程，实现缓存重建
            CACHE_REBUILD_EXECUTOR.submit(() ->{

                try {
                    //重建缓存
                    this.saveShop2Redis(id,20L);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //释放锁
                    unlock(lockKey);
                }

            });

            *//*
                注意：获取锁成功应该再次检测Redis缓存是否过期，做DoubleCheck。
                如果存在则无需重建缓存。
             *//*
        }

        //6.4返回过期的商铺信息
        return shop;
    }
 */


/*    public Shop queryWithMutex(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis中查询数据
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shopJSON)){
            //3.存在直接返回
            //FIXME 注意：这里需要对返回的结果把JSON反序列化为对象
            Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
            return shop;
        }
        //判断命中的是否是空值
        if (shopJSON != null){
            //返回一个错误信息
            return null;
        }
        //4. 实现缓存创建
        //4.1 获取互斥锁
        String lockKey = "locak:shop" + id;
        Shop shop = null;
        try {
            boolean isLock = tryLock(lockKey);
            //4.2 判断是否获取成功
            if (!isLock){
                //4.3 失败，根据ID查询数据库
                Thread.sleep(50);
                return queryWithMutex(id); //TODO 为什么要返回？
            }

            //5.不存在，根据id在数据库中查询信息
            shop = getById(id);

            //模拟重建的延时
            Thread.sleep(200);

            //6.如果数据库中也不存在，直接返回错误
            if (shop == null){
                //将空值写入Redis
                stringRedisTemplate.opsForValue().set(key,"",CACHE_NULL_TTL,TimeUnit.MINUTES);
                //返回错误信息
                return null;
            }

            //7.在数据库中存在的话，就将其写入Redis中
            //FIXME 注意：这里因为Mybatis——plus方法返回的shop是一个对象，添加到Redis中也需要将对象变为JSON格式的字符串
            stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonPrettyStr(shop));
            //stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonPrettyStr(shop),CACHE_SHOP_TTL,TimeUnit.MINUTES);
            //expire() 是为了给缓存设置有效期，避免缓存“永远不变”
            stringRedisTemplate.expire(key,CACHE_SHOP_TTL, TimeUnit.MINUTES);

        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //7.释放互斥锁
            unlock(lockKey);
        }
        //8.最后返回
        return shop;
    }*/

    /*public Shop queryWithPassThrough(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis中查询数据
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shopJSON)){
            //3.存在直接返回
            //FIXME 注意：这里需要对返回的结果把JSON格式的字符串类型变为对象
            Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
            return shop;
        }
        //判断命中的是否是空值
        if (shopJSON != null){
            //返回一个错误信息
            return null;
        }
        //4.不存在，根据id在数据库中查询信息
        Shop shop = getById(id);
        //5.如果数据库中也不存在，直接返回错误
        if (shop == null){
            //将空值写入Redis
            stringRedisTemplate.opsForValue().set(key,"",CACHE_NULL_TTL,TimeUnit.MINUTES);
            //返回错误信息
            return null;
        }

        //6.在数据库中存在的话，就将其写入Redis中
        //FIXME 注意：这里因为Mybatis——plus方法返回的shop是一个对象，添加到Redis中也需要将对象变为JSON格式的字符串
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonPrettyStr(shop));
        //stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonPrettyStr(shop),CACHE_SHOP_TTL,TimeUnit.MINUTES);
        //expire() 是为了给缓存设置有效期，避免缓存“永远不变”
        stringRedisTemplate.expire(key,CACHE_SHOP_TTL, TimeUnit.MINUTES);
        //7.最后返回
        return shop;
    }*/

/*
    *//**
     * 获取锁
     * @param key
     * @return
     *//*
    private boolean tryLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 10, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    *//**
     * 释放锁
     * @param key
     *//*
    private void unlock(String key){
        stringRedisTemplate.delete(key);
    }

    *//**
     *
     * @param id
     * @param expireSeconds
     *//*
    public void saveShop2Redis(Long id,Long expireSeconds) throws InterruptedException {
        //1.查询店铺数据
        Shop shop = getById(id);
        Thread.sleep(200);
        //2.封装逻辑过期时间
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        //3.写入Redis
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(redisData));
    }
*/


    /**
     *
     * @param shop
     * @return
     */
    //@Transactional 将方法或类中的数据库操作纳入一个事务中进行管理，确保数据的一致性和完整性
    // 被注解的方法所在的类必须是 Spring 管理的 Bean（如通过 @Service、@Component 等注解注册）
    @Override
    @Transactional
    public Result update(Shop shop) {
        Long id = shop.getId();
        if (id == null){
            return Result.fail("店铺ID不存");
        }
        //1.更新数据库
        updateById(shop);
        //2.删除缓存
        stringRedisTemplate.delete(CACHE_SHOP_KEY + id);

        return Result.ok();
    }
}
