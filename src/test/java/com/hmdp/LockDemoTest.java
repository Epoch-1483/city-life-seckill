package com.hmdp;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 演示 Lock（ReentrantLock）：体现它相对 synchronized 的「手动加锁释放」与「可超时 / 非阻塞」能力。
 *
 * 与 synchronized 的关键区别在这两个测试里非常直观：
 *  - lock()/unlock() 必须手动配对（放 finally），忘了就死锁；
 *  - tryLock() 拿不到锁立刻返回 false（不阻塞）；
 *  - tryLock(timeout) 支持超时放弃（synchronized 只能死等）。
 */
class LockDemoTest {

    private static final int THREAD_COUNT = 100;
    private static final int TIMES_PER_THREAD = 1000;
    private static final int EXPECTED = THREAD_COUNT * TIMES_PER_THREAD;

    /**
     * 1) 手动 lock()/unlock()（必须放 finally）：结果一定等于期望值。
     */
    @Test
    void testLockManual_correct() throws InterruptedException {
        LockCounter counter = new LockCounter();
        runThreads(counter::increment, THREAD_COUNT, TIMES_PER_THREAD);
        System.out.println("[ReentrantLock] 结果 = " + counter.getCount());
        assertEquals(EXPECTED, counter.getCount());
    }

    /**
     * 2) tryLock() 非阻塞：锁被「别的线程」占着时，立刻返回 false，而不是干等。
     *
     * 注意：ReentrantLock 是可重入的——同一线程已持有锁时再 tryLock() 会返回 true。
     * 所以要演示「拿不到返回 false」，必须由另一个线程来持有锁。
     */
    @Test
    void testTryLock_nonBlocking() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        CountDownLatch held = new CountDownLatch(1); // 子线程已拿到锁
        ExecutorService es = Executors.newSingleThreadExecutor();
        es.submit(() -> {
            lock.lock();
            try {
                held.countDown();     // 通知主线程：锁已经在我手里
                Thread.sleep(2000);   // 持有锁 2 秒，期间主线程来抢
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        held.await(); // 等子线程确实拿到锁后，主线程再试
        // 主线程立刻 tryLock：锁被别的线程占着，立即返回 false，不阻塞
        boolean acquired = lock.tryLock();
        es.shutdown();
        System.out.println("[tryLock 非阻塞] 获取结果 = " + acquired + " (期望 false：锁被其他线程占着)");
        assertFalse(acquired);
    }

    /**
     * 3) tryLock(timeout)：支持超时放弃（对比 synchronized 只能无限阻塞）。
     *    锁被占用时，最多等 1 秒后返回 false。
     */
    @Test
    void testTryLock_timeout() throws Exception {
        ReentrantLock lock = new ReentrantLock();
        lock.lock(); // 主线程占着锁，且本测试内不再释放
        ExecutorService es = Executors.newSingleThreadExecutor();
        long start = System.currentTimeMillis();
        // 子线程尝试最多等 1 秒获取锁
        boolean acquired = es.submit(() -> {
            try {
                return lock.tryLock(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }).get();
        long cost = System.currentTimeMillis() - start;
        es.shutdown();
        System.out.println("[tryLock(1s) 超时] 获取结果 = " + acquired
                + "，耗时 ≈ " + cost + "ms (期望 false 且 ≈1000ms 后返回)");
        assertFalse(acquired);
        assertTrue(cost >= 900, "应当等待约 1 秒才超时返回，实际只等了 " + cost + "ms");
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
        latch.await();
        es.shutdown();
    }

    /**
     * 用 ReentrantLock 保护的计数器。
     */
    static class LockCounter {
        private int count = 0;
        private final Lock lock = new ReentrantLock();

        int getCount() {
            return count;
        }

        void increment() {
            lock.lock();          // 手动加锁
            try {
                count++;
            } finally {
                lock.unlock();    // 必须在 finally 里释放，否则异常时会死锁
            }
        }
    }
}
