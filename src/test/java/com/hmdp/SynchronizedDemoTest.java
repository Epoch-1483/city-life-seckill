package com.hmdp;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 演示 synchronized：对比「不加任何同步」与「加 synchronized」在多线程累加时的结果差异。
 *
 * 结论直观体现：
 *  - 不加同步：多个线程同时读写 count，出现竞态，结果一定小于期望值；
 *  - 加 synchronized（方法或代码块）：同一时刻只有一个线程能进临界区，结果恒定正确。
 */
class SynchronizedDemoTest {

    private static final int THREAD_COUNT = 100;      // 启动 100 个线程
    private static final int TIMES_PER_THREAD = 1000; // 每个线程累加 1000 次
    private static final int EXPECTED = THREAD_COUNT * TIMES_PER_THREAD;

    /**
     * 不加任何同步：故意制造竞态，用于对比（不断言相等，因为结果不可预测）。
     */
    @Test
    void testWithoutSync_racy() throws InterruptedException {
        Counter counter = new Counter();
        runThreads(counter::incrementNoSync, THREAD_COUNT, TIMES_PER_THREAD);
        System.out.println("[不加同步] 结果 = " + counter.getCount()
                + " (期望 " + EXPECTED + "，通常远小于此值 → 证明出现了竞态)");
    }

    /**
     * 用 synchronized 方法：结果一定等于期望值。
     */
    @Test
    void testWithSyncMethod_correct() throws InterruptedException {
        Counter counter = new Counter();
        runThreads(counter::incrementSyncMethod, THREAD_COUNT, TIMES_PER_THREAD);
        System.out.println("[synchronized 方法] 结果 = " + counter.getCount());
        assertEquals(EXPECTED, counter.getCount());
    }

    /**
     * 用 synchronized 代码块（锁指定对象）：结果一定等于期望值。
     */
    @Test
    void testWithSyncBlock_correct() throws InterruptedException {
        Counter counter = new Counter();
        runThreads(counter::incrementSyncBlock, THREAD_COUNT, TIMES_PER_THREAD);
        System.out.println("[synchronized 代码块] 结果 = " + counter.getCount());
        assertEquals(EXPECTED, counter.getCount());
    }

    /**
     * 工具方法：起 N 个线程，每个线程循环调用 increment Times 次，全部完成后才返回。
     */
    private void runThreads(Runnable task, int threadCount, int timesPerThread) throws InterruptedException {
        ExecutorService es = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        for (int i = 0; i < threadCount; i++) {
            es.submit(() -> {
                try {
                    for (int j = 0; j < timesPerThread; j++) {
                        task.run();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();   // 主线程等待所有线程跑完
        es.shutdown();
    }

    /**
     * 被多线程操作的共享计数器，提供三种递增方式用于对比。
     */
    static class Counter {
        private int count = 0;
        private final Object lock = new Object();

        int getCount() {
            return count;
        }

        // 没有同步：线程不安全（count++ 不是原子操作，读-改-写会相互覆盖）
        void incrementNoSync() {
            count++;
        }

        // synchronized 方法：锁的是 this（进入方法 JVM 自动加锁，退出自动释放）
        synchronized void incrementSyncMethod() {
            count++;
        }

        // synchronized 代码块：锁的是 lock 对象（更细粒度，可指定任意对象作为锁）
        void incrementSyncBlock() {
            synchronized (lock) {
                count++;
            }
        }
    }
}
