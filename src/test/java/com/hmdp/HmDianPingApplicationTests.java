package com.hmdp;

import com.hmdp.entity.Shop;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisIdWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import javax.annotation.Resource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.CACHE_SHOP_KEY;

@SpringBootTest
class HmDianPingApplicationTests {

    @Resource
    private ShopServiceImpl shopService;

    @Resource
    private CacheClient cacheClient;

    @Resource
    private RedisIdWorker redisIdWorker;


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
}
