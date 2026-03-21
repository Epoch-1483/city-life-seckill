--1.参数列表
--1.1优惠卷Id
local voucherId = ARGV[1]
--1.2用户ID
local userId = ARGV[2]
--1.3订单ID
local orderId = ARGV[3]

--2.数据key
--2.1库存key
local stockKey = "seckill:stock:" .. voucherId
--2.2订单key
local orderKey = "seckill:order:" .. voucherId

--3.脚本业务
--3.1判断库存是否充足get stockkey
--if (tonumber(redis.call("get", stockKey)) <= 0) then
--    --库存不足
--    return 1
--end
-- 3. 获取库存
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