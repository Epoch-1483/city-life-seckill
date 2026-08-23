package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.Voucher;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IVoucherService extends IService<Voucher> {

    Result queryVoucherOfShop(Long shopId);

    void addSeckillVoucher(Voucher voucher);

    /**
     * 将秒杀券的活动时间写入 Redis，供 seckill.lua 做时间校验
     *
     * @param seckillVoucher 秒杀券信息
     */
    void cacheSeckillInfo(SeckillVoucher seckillVoucher);

}
