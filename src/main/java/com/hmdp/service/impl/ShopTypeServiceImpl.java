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

import javax.annotation.Resource;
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
        //5.不存在查询数据库中是否有信息
        List<ShopType> shoplist = query().list();
        //6.再次判断是否存在
        if (CollectionUtil.isEmpty(shoplist)){
            //不存在直接返回错误
            return Result.fail("没有数据");
        }
        //存在添加到Redis缓存中去
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonPrettyStr(shoplist));
        //expire() 是为了给缓存设置有效期，避免缓存“永远不变”
        stringRedisTemplate.expire(key,CACHE_SHOP_TYPE_TTL, TimeUnit.MINUTES);

        return Result.ok(shoplist);
    }
}
