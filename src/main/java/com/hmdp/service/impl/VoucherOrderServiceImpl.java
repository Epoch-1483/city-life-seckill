package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.service.IVoucherService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author DriftBoat
 * @since 2026-03-15
 */
@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder>
        implements IVoucherOrderService {

    @Resource
    private ISeckillVoucherService iSeckillVoucherService;

    @Resource
    private IVoucherService iVoucherService;

    @Resource
    private RedisIdWorker redisIdWorker; // 注入它为了获取全局唯一id

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 注入 RedissonClient 是为了让在代码里能方便、安全地使用 Redis 的高级功能（比如分布式锁、延时队列、原子计数器等），
     * 而这些功能是普通 Redis 客户端（如 Jedis）难以实现或需要大量手写代码的。
     */
    @Resource
    private RedissonClient redissonClient; // 不写RedissonConfig这个配置类就无法注入这个RedissonClient

    // 定义 Lua 脚本对象
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;
    private static final DefaultRedisScript<Long> SECKILL_COMPENSATE_SCRIPT;
    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
        SECKILL_COMPENSATE_SCRIPT = new DefaultRedisScript<>();
        SECKILL_COMPENSATE_SCRIPT.setLocation(new ClassPathResource("seckill_compensate.lua"));
        SECKILL_COMPENSATE_SCRIPT.setResultType(Long.class);
    }

    // 线程池
    private static final ExecutorService SECKILL_ORDER_EXECUTOR = Executors.newSingleThreadExecutor();

    // private ExecutorService SECKILL_ORDER_EXECUTOR;
    private volatile boolean running = true;

    private static final String STREAM_KEY = "stream.orders";
    private static final String STREAM_GROUP = "g1";
    private static final String STREAM_DEAD_LETTER_KEY = "stream.orders.dlq";
    private static final String STREAM_RETRY_KEY = "stream.orders:retry";
    private static final long MAX_RETRY_COUNT = 3;
    private final String consumerName = "order-" + UUID.randomUUID();

    @Lazy
    @Resource
    private IVoucherOrderService self;

    @PostConstruct // 会启动一个独立的后台线程
    private void init() {
        // SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
        // 延迟启动改为初始化失败重试：不再依赖固定 sleep，Redis 未就绪时指数退避直至成功
        SECKILL_ORDER_EXECUTOR.submit(() -> {
            log.info("初始化订单 Stream 消费者组...");
            initializeStreamGroupWithRetry();
            log.info("启动订单处理线程...");
            new VoucherOrderHandler().run();
        });
    }

    private void initializeStreamGroupWithRetry() {
        long backoffMs = 2000;
        while (running) {
            try {
                initializeStreamGroup();
                return;
            } catch (Exception e) {
                log.warn("初始化 Stream 消费者组失败，{}ms 后重试", backoffMs, e);
                try {
                    Thread.sleep(backoffMs);
                    backoffMs = Math.min(backoffMs * 2, 30_000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.warn("初始化重试被中断，放弃创建消费者组");
                    return;
                }
            }
        }
    }

    private void initializeStreamGroup() {
        stringRedisTemplate.execute((RedisConnection connection) -> {
            try {
                connection.execute(
                        "XGROUP",
                        "CREATE".getBytes(),
                        STREAM_KEY.getBytes(),
                        STREAM_GROUP.getBytes(),
                        "0".getBytes(),
                        "MKSTREAM".getBytes());
                log.info("创建订单 Stream 消费者组成功: {}", STREAM_GROUP);
            } catch (RuntimeException e) {
                if (e.getMessage() == null || !e.getMessage().contains("BUSYGROUP")) {
                    throw e;
                }
            }
            return null;
        });
    }

    // 这个线程会持续运行，监听 Redis Stream 中的订单消息
    /**
     * 应用关闭时的清理工作
     */
    @PreDestroy
    public void destroy() {
        log.info("开始关闭订单处理线程...");
        running = false;

        // 关闭线程池
        SECKILL_ORDER_EXECUTOR.shutdown();

        try {
            // 等待线程结束，最多等待 10 秒
            if (!SECKILL_ORDER_EXECUTOR.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)) {
                log.warn("订单处理线程未能在指定时间内结束，强制关闭");
                SECKILL_ORDER_EXECUTOR.shutdownNow();
            }
            log.info("订单处理线程已关闭");
        } catch (InterruptedException e) {
            log.error("关闭线程池时被中断", e);
            SECKILL_ORDER_EXECUTOR.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 这是一个基于 Redis Stream 的订单异步处理器，用于处理秒杀优惠券订单
     */
    // 线程任务
    private class VoucherOrderHandler implements Runnable {
        String queueName = STREAM_KEY;

        @Override
        public void run() {
            // 无限循环，持续监听
            while (running) {
                try {
                    // 1.获取队列中的订单信息,读取 Redis Stream 消息
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from(STREAM_GROUP, consumerName),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)), // 每次读 1 条，阻塞 2 秒
                            StreamOffset.create(queueName, ReadOffset.lastConsumed()) // 从上次消费的位置继续
                    );

                    // 2.判断消息获取是否成功
                    if (list == null || list.isEmpty()) {
                        // 获取失败，说明没有信息，继续下一次循环
                        continue;
                    }
                    // 解析消息中的订单信息
                    MapRecord<String, Object, Object> record = list.get(0);
                    Map<Object, Object> values = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(values, new VoucherOrder(), true);

                    // 3.如果获取成功，创建订单
                    if (!processRecord(record, voucherOrder)) {
                        handlePendingList();
                    }

                } catch (Exception e) {
                    log.error("处理订单异常，尝试处理pending-list", e);
                    try {
                        handlePendingList();
                    } catch (Exception ex) {
                        log.error("处理pending-list也失败，等待5秒后重试", ex);
                        try {
                            Thread.sleep(5000);
                        } catch (InterruptedException exc) {
                            Thread.currentThread().interrupt();
                            log.error("等待被中断", exc);
                            break;
                        }
                    }
                }
            }
            log.info("订单处理线程正常退出");
        }

        private void handlePendingList() {

            while (running) {
                try {
                    // 1.获取队列中的订单信息,读取 Redis Stream 消息
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from(STREAM_GROUP, consumerName),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)), // 每次读 1 条，阻塞 2 秒
                            StreamOffset.create(queueName, ReadOffset.from("0")) // 从上次消费的位置继续
                    );

                    // 2.判断消息获取是否成功
                    if (list == null || list.isEmpty()) {
                        // 获取失败，说明pending-list没有信息，结束下一次循环
                        break;
                    }
                    // 解析消息中的订单信息
                    MapRecord<String, Object, Object> record = list.get(0);
                    Map<Object, Object> values = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(values, new VoucherOrder(), true);
                    // 3.如果获取成功，创建订单
                    processRecord(record, voucherOrder);

                } catch (Exception e) {
                    log.error("处理pending-list订单异常", e);
                    // 不再抛出异常，而是根据 running 标志决定是否继续
                    if (!running) {
                        log.info("应用正在关闭，退出 pending-list 处理");
                        break;
                    }
                    try {
                        Thread.sleep(1000); // 短暂等待后重试
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        log.info("pending-list 处理被中断");
                        break;
                    }
                }
            }

        }

        private boolean processRecord(MapRecord<String, Object, Object> record, VoucherOrder voucherOrder) {
            String recordId = record.getId().getValue();
            if (handleVoucherOrder(voucherOrder)) {
                stringRedisTemplate.opsForStream().acknowledge(STREAM_GROUP, record);
                stringRedisTemplate.opsForHash().delete(STREAM_RETRY_KEY, recordId);
                return true;
            }
            Long retryCount = stringRedisTemplate.opsForHash().increment(STREAM_RETRY_KEY, recordId, 1);
            if (retryCount != null && retryCount >= MAX_RETRY_COUNT) {
                compensateReservation(voucherOrder);
                Map<String, String> deadLetter = Map.of(
                        "recordId", recordId,
                        "orderId", voucherOrder.getId().toString(),
                        "userId", voucherOrder.getUserId().toString(),
                        "voucherId", voucherOrder.getVoucherId().toString(),
                        "reason", "retry_exhausted");
                stringRedisTemplate.opsForStream().add(
                        StreamRecords.mapBacked(deadLetter).withStreamKey(STREAM_DEAD_LETTER_KEY));
                stringRedisTemplate.opsForStream().acknowledge(STREAM_GROUP, record);
                stringRedisTemplate.opsForHash().delete(STREAM_RETRY_KEY, recordId);
                log.error("订单消息重试耗尽，已补偿并转入死信队列，recordId: {}, orderId: {}",
                        recordId, voucherOrder.getId());
                return true;
            }
            return false;
        }
    }

    /*
     * //阻塞队列
     * private BlockingQueue<VoucherOrder> orderTasks = new
     * ArrayBlockingQueue<>(1024 * 1024);
     * //线程任务
     * private class VoucherOrderHandler implements Runnable{
     * 
     * @Override
     * public void run() {
     * while (true){
     * try {
     * //1.获取队列中的订单信息
     * VoucherOrder voucherOrder = orderTasks.take();
     * //2.创建订单
     * handleVoucherOrder(voucherOrder);
     * }catch (Exception e){
     * log.error("处理订单异常", e);
     * }
     * }
     * }
     * }
     */

    private boolean handleVoucherOrder(VoucherOrder voucherOrder) {
        // 1.获取用户
        Long userId = voucherOrder.getUserId();
        // 2.创建锁对象
        RLock lock = redissonClient.getLock("lock:order:" + userId);
        // 3.获取锁
        boolean isLock = lock.tryLock();
        // 4.判断锁是否成功
        if (!isLock) {
            log.warn("订单锁获取失败，消息保留在 pending-list 中等待重试，userId: {}", userId);
            return false;
        }
        try {
            self.createVoucherOrder(voucherOrder);
            return true;
        } catch (DuplicateKeyException e) {
            log.info("订单已存在，按幂等成功处理，userId: {}, voucherId: {}",
                    userId, voucherOrder.getVoucherId());
            return true;
        } catch (InsufficientDatabaseStockException e) {
            compensateReservation(voucherOrder);
            log.warn("数据库库存不足，已补偿 Redis 预扣库存，orderId: {}", voucherOrder.getId());
            return true;
        } catch (Exception e) {
            log.error("创建订单失败，orderId: {}", voucherOrder.getId(), e);
            return false;
        } finally {
            lock.unlock();
        }
    }

    private void compensateReservation(VoucherOrder voucherOrder) {
        stringRedisTemplate.execute(
                SECKILL_COMPENSATE_SCRIPT,
                Collections.emptyList(),
                voucherOrder.getVoucherId().toString(),
                voucherOrder.getUserId().toString());
    }

    private static class InsufficientDatabaseStockException extends RuntimeException {
    }

    /**
     * 秒杀优惠券
     * 
     * @param voucherId
     * @return
     */
    /*
     * @Override
     * public Result seckillVoucher(Long voucherId) {
     * //1.查询优惠卷
     * SeckillVoucher voucher = iSeckillVoucherService.getById(voucherId);
     * //2.判断秒杀时间是否开始
     * if(voucher.getBeginTime().isAfter(LocalDateTime.now())){
     * //尚未开始
     * return Result.fail("秒杀尚未开始！");
     * }
     * //3.判断秒杀时间段是否已经结束
     * if (voucher.getEndTime().isBefore(LocalDateTime.now())){
     * //已经结束
     * return Result.fail("秒杀已经结束！");
     * }
     * //4.判断库存是否充足
     * if(voucher.getStock() < 1){
     * //库存不足
     * return Result.fail("库存不足");
     * }
     * 
     * //先获取锁提交事务再释放锁
     * Long userId = UserHolder.getUser().getId();
     * //创建锁对象
     * //SimpleRedisLock lock = new SimpleRedisLock("order:" + userId,
     * stringRedisTemplate);
     * // 获取一个分布式锁,一把可重入锁
     * RLock lock = redissonClient.getLock("lock:order:" + userId);
     * 
     * //获取锁
     * boolean isLock = lock.tryLock();//无参，失败不等待
     * 
     * if (!isLock){
     * //获取锁失败，返回错误或重试
     * return Result.fail("不允许重复下单");
     * }
     * 
     * try {
     * //获取当前对象的代理对象（事务），确保事务生效
     * IVoucherOrderService proxy = (IVoucherOrderService)
     * AopContext.currentProxy();
     * return proxy.createVoucherOrder(voucherId);
     * } catch (IllegalStateException e) {
     * throw new RuntimeException(e);
     * } finally {
     * //释放锁
     * lock.unlock();
     * }
     */
    /*
     * synchronized (userId.toString().intern()) {
     * //获取当前对象的代理对象（事务），确保事务生效
     * IVoucherOrderService proxy = (IVoucherOrderService)
     * AopContext.currentProxy();
     * return proxy.createVoucherOrder(voucherId);
     * }
     *//*
        * 
        * }
        */

    /**
     * 秒杀优惠券,任何人创建订单都会先进入下面逻辑。
     * 活动时间、库存、一人一单校验全部在 seckill.lua 内原子完成，入口不访问数据库
     *
     * @param voucherId
     * @return
     */
    @Override
    public Result seckillVoucher(Long voucherId) {
        // 获取用户id
        Long userId = UserHolder.getUser().getId();
        // 获取订单ID
        long orderId = redisIdWorker.nextId("order");
        // 1.执行lua脚本
        Long result = doSeckillInRedis(voucherId, userId, orderId);

        // 2.活动信息未预热（存量数据没有 seckill:info key）：回源数据库预热后重试一次
        if (result != null && result == 5) {
            SeckillVoucher voucher = iSeckillVoucherService.getById(voucherId);
            if (voucher == null) {
                return Result.fail("优惠券不存在");
            }
            iVoucherService.cacheSeckillInfo(voucher);
            result = doSeckillInRedis(voucherId, userId, orderId);
        }

        // 3.判断结果是为0
        int r = result == null ? -1 : result.intValue();
        if (r != 0) {
            // 3.1不为0，代表没有购买资格
            return Result.fail(seckillFailMessage(r));
        }

        // 4.返回订单ID
        return Result.ok(orderId);
    }

    private Long doSeckillInRedis(Long voucherId, Long userId, long orderId) {
        return stringRedisTemplate.execute(
                SECKILL_SCRIPT, // Lua 脚本本身
                Collections.emptyList(), // Lua 脚本没有使用 KEYS，而是把所有需要的 key 直接拼在 ARGV 中
                voucherId.toString(), userId.toString(), String.valueOf(orderId));// ARGV 参数（值参数）
    }

    private static String seckillFailMessage(int code) {
        return switch (code) {
            case 1 -> "库存不足";
            case 2 -> "不能重复下单";
            case 3 -> "秒杀尚未开始";
            case 4 -> "秒杀已经结束";
            case 5 -> "活动信息加载失败，请稍后重试";
            case 6 -> "优惠券不存在";
            default -> "秒杀失败";
        };
    }

    /**
     * 秒杀优惠券,任何人创建订单都会先进入下面逻辑
     * 
     * @param voucherId
     * @return
     */

    /*
     * @Override
     * public Result seckillVoucher(Long voucherId) {
     * 
     * 
     * //获取用户id
     * Long userId = UserHolder.getUser().getId();
     * //1.执行lua脚本
     * Long result = stringRedisTemplate.execute(
     * SECKILL_SCRIPT, //Lua 脚本本身
     * Collections.emptyList(), //Lua 脚本没有使用 KEYS，而是把所有需要的 key 直接拼在 ARGV 中
     * voucherId.toString(), userId.toString());//ARGV 参数（值参数）
     * 
     * //2.判断结果是为0
     * int r = result.intValue();
     * if (r != 0) {
     * //2.1不为0，代表没有购买资格
     * return Result.fail(r == 1 ? "库存不足" : "不能重复下单");
     * }
     * 
     * //2.2为0 ，有购买资格，把下单信息保存到阻塞队列
     * VoucherOrder voucherOrder = new VoucherOrder();
     * //TODO 保存阻塞队列
     * //2.3订单id
     * long orderId = redisIdWorker.nextId("order");
     * voucherOrder.setId(orderId);
     * //2.4用户id
     * voucherOrder.setUserId(userId);
     * //2.5代金券id
     * voucherOrder.setVoucherId(voucherId);
     * 
     * //把上面的订单创建并放入阻塞队列
     * orderTasks.add(voucherOrder);
     * 
     * //获取代理对象
     * proxy = (IVoucherOrderService) AopContext.currentProxy();
     * 
     * //3.返回订单ID
     * return Result.ok(orderId);
     * 
     * }
     */

    /**
     * 创建订单
     *
     * @param voucherOrder
     */

    @Transactional // 有两张表操作需要加上失误进行回滚
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        // 5.一人一单
        // 幂等由数据库唯一索引 uk_user_voucher 兜底：并发下重复插入抛 DuplicateKeyException，
        // 由 handleVoucherOrder 捕获并按幂等成功处理，无需再额外count查询
        Long userId = voucherOrder.getUserId();

        // 6.扣减库存
        boolean success = iSeckillVoucherService.update() // 这个.update() 不是执行 SQL，而是“开始构建一个更新操作”.是 构造器的起点（返回一个更新构建器对象）
                .setSql("stock = stock - 1") // 告诉数据库：“把 stock 字段的值减 1”
                .eq("voucher_id", voucherOrder.getVoucherId()).gt("stock", 0) // 设置 WHERE 条件：voucher_id = ? and stock >
                                                                              // 0
                .update(); // 这才是真正执行数据库更新的方法！ 它会把前面构建好的 SQL 发送到数据库执行，并返回是否成功（boolean）
        if (!success) {
            throw new InsufficientDatabaseStockException();
        }

        /*
         * //7.创建订单
         * VoucherOrder voucherOrder = new VoucherOrder();
         * //7.1订单id
         * long orderId = redisIdWorker.nextId("order");
         * voucherOrder.setId(orderId);
         * //7.2用户id
         * 
         * voucherOrder.setUserId(userId);
         * //7.3代金券id
         * voucherOrder.setVoucherId(voucherOrder);
         */
        if (!save(voucherOrder)) {
            throw new IllegalStateException("订单保存失败");
        }

        // 返回订单id
        // return Result.ok(orderId);

    }
}
