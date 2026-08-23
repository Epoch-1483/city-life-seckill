package com.hmdp;

import com.hmdp.entity.Shop;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisIdWorker;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import jakarta.annotation.Resource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.CACHE_SHOP_KEY;

@SpringBootTest
class HmDianPingApplicationTests {

    @Resource
    private ShopServiceImpl shopService;

    @Resource
    private CacheClient cacheClient;

    @Resource
    private RedisIdWorker redisIdWorker;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private ExecutorService es = Executors.newFixedThreadPool(500);

    @Test
    void testSaveShop() throws InterruptedException {
        Shop shop = shopService.getById(1L);
        cacheClient.setWithLogicalExpire(CACHE_SHOP_KEY + 1L,shop,10L, TimeUnit.SECONDS);

    }

    @Test
    void testIdWork() throws InterruptedException {
        //让主线程等待，直到其他 300 个线程全部完成任务后，才继续执行后续代码。
        //表示这个“门闩”需要被 countDown() 调用 300 次 才会“打开”（即 await() 不再阻塞）。
        CountDownLatch latch = new CountDownLatch(300);

        Runnable task = () -> {
            for (int i = 0; i < 100; i++) {
                long id = redisIdWorker.nextId("order");
                System.out.println("id = " + id);
            }
            //当一个线程跑完自己的 100 次 ID 生成后，就调用一次 countDown()，将计数器减 1
            latch.countDown();
        };
        long begin = System.currentTimeMillis();
        for (int i = 0; i < 300; i++) {
            es.submit(task);
        }
        //主线程在这里会阻塞，直到计数器减到 0（也就是 300 个线程都完成了任务）。
        latch.await();
        long end = System.currentTimeMillis();
        //如果没有 CountDownLatch，主线程可能在提交完任务后立刻执行到这里，此时很多任务还没跑完，测出来的时间就不准确。
        System.out.println("time = " + (end - begin));

    }

    /**
     * 把数据库中所有店铺的位置信息批量导入到 Redis 中，以便后续实现"查找附近的店铺"这类基于地理位置的功能
     */
    @Test
    @Disabled("手工脚本：一次性导入存量店铺GEO数据，需本地MySQL+Redis，按需手动执行")
    void loadShopData() {
        //1.查询店铺信息
        List<Shop> list = shopService.list();
        //2.把所有店铺按照 typeId（店铺类型ID）进行分组
        Map<Long, List<Shop>> map = list.stream().collect(Collectors.groupingBy(Shop::getTypeId));
        //3.分批写入
        for (Map.Entry<Long, List<Shop>> entry : map.entrySet()) {
            //3.1.获取类型id
            Long typeId = entry.getKey();
            String key = "shop:geo:" + typeId;
            //3.2.获取同类型的店铺列表
            List<Shop> value = entry.getValue();
            //3.3 准备地理位置数据
            List<RedisGeoCommands.GeoLocation<String>> locations = new ArrayList<>(value.size());
            for (Shop shop : value) {
                //stringRedisTemplate.opsForGeo().add(key,new Point(shop.getX(),shop.getY()),shop.getId().toString());
                locations.add(new RedisGeoCommands.GeoLocation<>(
                        shop.getId().toString(),
                        new Point(shop.getX(),shop.getY())
                ));
            }
            //3.4 批量写入 Redis
            stringRedisTemplate.opsForGeo().add(key,locations);
        }

    }
    @Test
    @Disabled("HyperLogLog学习实验：写真实key hll1，按需手动执行")
    void testHyperLogLog() {
        // 准备数组，装用户数据
        String[] users = new String[1000];
        // 数组角标
        int index = 0;
        for (int i = 1; i <= 1000000; i++) {
            index = i % 1000;
            // 赋值
            users[index] = "user_" + i;
            // 每1000条发送一次
            if (i % 1000 == 0) {
                //发送到Redis中去
                stringRedisTemplate.opsForHyperLogLog().add("hll1", users);
            }
        }
        // 统计数量
        Long size = stringRedisTemplate.opsForHyperLogLog().size("hll1");
        System.out.println("size = " + size);
    }

}
