package com.hmdp.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;


    @Override
    public Result queryTypeList() {
        String key = CACHE_SHOP_TYPE_KEY;
        //1.获取key
        String shopTypes = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shopTypes)){
            //4.如果存在直接返回
            List<ShopType> shopTypeList = JSONUtil.toList(shopTypes, ShopType.class);
            return Result.ok(shopTypeList);
        }
        //3.命中空值缓存，说明数据库中也没有类型数据
        if (shopTypes != null){
            return Result.fail("没有数据");
        }
        //4.不存在查询数据库中是否有信息
        List<ShopType> shoplist = query().list();
        //5.再次判断是否存在
        if (CollectionUtil.isEmpty(shoplist)){
            //不存在，写入短TTL空值缓存，防止每次请求都穿透到数据库
            stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
            return Result.fail("没有数据");
        }
        //6.存在，写入Redis缓存；set与TTL一步完成，避免两步之间进程崩溃留下永不过期的key
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shoplist), CACHE_SHOP_TYPE_TTL, TimeUnit.MINUTES);

        return Result.ok(shoplist);
    }
}
