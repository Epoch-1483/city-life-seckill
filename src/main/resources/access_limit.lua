-- access_limit.lua 滑动窗口限流
-- 思路：用 Redis 的 ZSet（有序集合）保存「最近 N 秒内的每一次请求」
--   - score = 请求发生时的毫秒时间戳
--   - member = 唯一标识（时间戳 + 随机数，避免同一毫秒内 member 冲突）
-- KEYS[1] = 限流 key（zset）
-- ARGV[1] = 窗口大小（秒）
-- ARGV[2] = 窗口内允许的最大请求次数

-- 1. 拿到 Redis 服务器当前时间（秒 + 微秒），拼成毫秒时间戳
local time = redis.call('TIME')
local nowMs = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

-- 2. 窗口起始时间 = 当前时间 - 窗口大小（毫秒）
local windowMs = tonumber(ARGV[1]) * 1000
local windowStart = nowMs - windowMs

-- 3. 删除窗口之外的旧请求记录（score 在 [0, windowStart] 的都过期了）
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, windowStart)

-- 4. 记录本次请求（member 加随机数保证唯一，防止同毫秒覆盖）
local member = nowMs .. '-' .. math.random(100000, 999999)
redis.call('ZADD', KEYS[1], nowMs, member)

-- 5. 设置过期时间：窗口大小 + 1 秒，避免冷数据常驻内存
redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]) + 1)

-- 6. 返回当前窗口内的请求总数（交给 Java 侧判断是否超过阈值）
return redis.call('ZCARD', KEYS[1])
