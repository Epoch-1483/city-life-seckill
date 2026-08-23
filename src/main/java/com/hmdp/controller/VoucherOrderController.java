package com.hmdp.controller;


import com.hmdp.dto.Result;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.utils.UserHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author DriftBoat
 * @since 2026-03-15
 */
@RestController
@RequestMapping("/voucher-order")
public class VoucherOrderController {
    @Resource
    private IVoucherOrderService iVoucherOrderService;

    @PostMapping("seckill/{id}")
    public Result seckillVoucher(@PathVariable("id") Long voucherId) {

        return iVoucherOrderService.seckillVoucher(voucherId);
    }

    /**
     * 查询当前用户的订单列表。
     * 注意：秒杀是异步受理，抢购成功后订单由后台线程落库，
     * 落库前通过本接口查不到，属于预期的"处理中"窗口
     */
    @GetMapping("/list")
    public Result queryMyOrders() {
        Long userId = UserHolder.getUser().getId();
        List<VoucherOrder> orders = iVoucherOrderService.query()
                .eq("user_id", userId)
                .orderByDesc("create_time")
                .list();
        return Result.ok(orders);
    }
}
