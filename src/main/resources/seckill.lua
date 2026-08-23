--1.参数列表
--1.1优惠卷Id
local voucherId = ARGV[1]
--1.2用户ID
local userId = ARGV[2]
--1.3订单ID
local orderId = ARGV[3]

--2.数据key
--2.0活动信息key（beginTime/endTime，epoch毫秒，上架时写入）
local infoKey = "seckill:info:" .. voucherId
--2.1库存key
local stockKey = "seckill:stock:" .. voucherId
--2.2订单key
local orderKey = "seckill:order:" .. voucherId

--3.脚本业务
--3.0校验活动时间
--活动信息与库存一样由上架时写入；存量数据没有活动信息时返回5，由应用回源数据库预热后重试
if (redis.call("EXISTS", infoKey) == 0) then
    if (redis.call("EXISTS", stockKey) == 1) then
        --已上架但活动信息缺失，需要应用回源预热后重试
        return 5
    end
    --连库存key都不存在，视为优惠券不存在或未上架
    return 6
end
--用Redis服务端时间判断，避免应用机器与Redis时钟不一致
local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local times = redis.call("HMGET", infoKey, "beginTime", "endTime")
local beginTime = times[1]
local endTime = times[2]
if (beginTime and beginTime ~= "" and tonumber(beginTime) > nowMs) then
    --尚未开始
    return 3
end
if (endTime and endTime ~= "" and tonumber(endTime) < nowMs) then
    --已经结束
    return 4
end

-- 3.1 获取库存
local stock = redis.call("GET", stockKey)

-- 3.1 如果库存 key 不存在，或库存 <= 0，返回库存不足
if not stock or tonumber(stock) <= 0 then
    return 1
end

--3.2判断用户是否下单
if (redis.call("sismember", orderKey, userId) == 1) then
    --用户已下单,重复下单
    return 2
end

--3.3扣减库存
redis.call("incrby", stockKey, -1)
--3.4下单（保存用户）
redis.call("sadd", orderKey, userId)
--3.5 发送消息到队列中，XADD stream.orders * k1 v1 k2 v2 ...
redis.call("xadd", "stream.orders", "*", "userId", userId, "voucherId", voucherId, "id", orderId)

return 0
