-- KEYS[1]: ticket:v1:session:{sessionId}:stock  (Hash: seatId -> "1" AVAILABLE / "0" UNAVAILABLE)
-- KEYS[2]: ticket:v1:session:{sessionId}:quota  (Hash: userId -> usedCount)
-- ARGV[1]: userId
-- ARGV[2]: seatCount
-- ARGV[3..N]: seatIds

if redis.call('EXISTS', KEYS[1]) == 0 then
    return 0
end

local userId = ARGV[1]
local seatCount = tonumber(ARGV[2])

for i = 3, #ARGV do
    if redis.call('HEXISTS', KEYS[1], ARGV[i]) == 1 then
        redis.call('HSET', KEYS[1], ARGV[i], '1')
    end
end

local currentUsed = tonumber(redis.call('HGET', KEYS[2], userId) or '0')
local nextUsed = currentUsed - seatCount
if nextUsed < 0 then
    nextUsed = 0
end
redis.call('HSET', KEYS[2], userId, tostring(nextUsed))

return 1
