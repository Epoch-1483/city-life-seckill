package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.ZoneId;

import static com.hmdp.utils.RedisConstants.SECKILL_INFO_KEY;
import static com.hmdp.utils.RedisConstants.SECKILL_STOCK_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherServiceImpl extends ServiceImpl<VoucherMapper, Voucher> implements IVoucherService {

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryVoucherOfShop(Long shopId) {
        // 查询优惠券信息
        List<Voucher> vouchers = getBaseMapper().queryVoucherOfShop(shopId);
        // 返回结果
        return Result.ok(vouchers);
    }

    @Override
    @Transactional
    public void addSeckillVoucher(Voucher voucher) {
        // 保存优惠券
        save(voucher);
        // 保存秒杀信息
        SeckillVoucher seckillVoucher = new SeckillVoucher();
        seckillVoucher.setVoucherId(voucher.getId());
        seckillVoucher.setStock(voucher.getStock());
        seckillVoucher.setBeginTime(voucher.getBeginTime());
        seckillVoucher.setEndTime(voucher.getEndTime());
        seckillVoucherService.save(seckillVoucher);

        //保存到redis中
        stringRedisTemplate.opsForValue().set(
                SECKILL_STOCK_KEY + voucher.getId(),
                voucher.getStock().toString());
        //活动时间一并写入，秒杀入口的全部资格校验都在Redis内完成
        cacheSeckillInfo(seckillVoucher);
    }

    @Override
    public void cacheSeckillInfo(SeckillVoucher seckillVoucher) {
        //beginTime/endTime存epoch毫秒，seckill.lua用Redis TIME（绝对时间）比较；
        //LocalDateTime本身无时区语义，按系统默认时区解释，部署机时区需与业务时区一致
        Map<String, String> info = new HashMap<>();
        info.put("beginTime", toEpochMilli(seckillVoucher.getBeginTime()));
        info.put("endTime", toEpochMilli(seckillVoucher.getEndTime()));
        stringRedisTemplate.<String, String>opsForHash()
                .putAll(SECKILL_INFO_KEY + seckillVoucher.getVoucherId(), info);
    }

    private static String toEpochMilli(LocalDateTime time) {
        if (time == null) {
            return "";
        }
        return String.valueOf(time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
    }


}
