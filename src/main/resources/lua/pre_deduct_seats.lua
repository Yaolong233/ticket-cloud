-- KEYS[1]: ticket:v1:session:{sessionId}:stock  (Hash: seatId -> "1" AVAILABLE / "0" UNAVAILABLE)
-- KEYS[2]: ticket:v1:session:{sessionId}:meta   (Hash: preheated, status, maxBuyLimit)
-- KEYS[3]: ticket:v1:session:{sessionId}:quota  (Hash: userId -> usedCount)
-- ARGV[1]: userId
-- ARGV[2]: seatCount
-- ARGV[3..N]: seatIds
-- Returns: 1=SUCCESS, 0=NOT_PREHEATED, -1=SEAT_UNAVAILABLE, -2=QUOTA_EXCEEDED, -3=SALE_UNAVAILABLE

if redis.call('EXISTS', KEYS[2]) == 0 or redis.call('HGET', KEYS[2], 'preheated') ~= '1' then
    return 0
end

if redis.call('HGET', KEYS[2], 'status') ~= 'PUBLISHED' then
    return -3
end

local userId = ARGV[1]
local seatCount = tonumber(ARGV[2])
local maxBuyLimit = tonumber(redis.call('HGET', KEYS[2], 'maxBuyLimit') or '0')
local currentUsed = tonumber(redis.call('HGET', KEYS[3], userId) or '0')

if currentUsed + seatCount > maxBuyLimit then
    return -2
end

for i = 3, #ARGV do
    if redis.call('HGET', KEYS[1], ARGV[i]) ~= '1' then
        return -1
    end
end

for i = 3, #ARGV do
    redis.call('HSET', KEYS[1], ARGV[i], '0')
end
redis.call('HINCRBY', KEYS[3], userId, seatCount)

return 1
