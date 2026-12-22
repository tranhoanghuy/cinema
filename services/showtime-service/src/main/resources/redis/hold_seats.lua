-- Atomically holds every requested seat for one booking, or none of them.
-- KEYS[1..n]  seat keys            ARGV[1]       booking id
-- KEYS[n+1]   booking index key    ARGV[2]       ttl in milliseconds
--                                  ARGV[3..n+2]  seat ids (same order as KEYS)
-- Returns the seat ids held by another booking; empty means the hold succeeded.
local n = #KEYS - 1
local conflicts = {}
for i = 1, n do
  local holder = redis.call('GET', KEYS[i])
  if holder and holder ~= ARGV[1] then
    table.insert(conflicts, ARGV[i + 2])
  end
end
if #conflicts > 0 then
  return conflicts
end
for i = 1, n do
  redis.call('SET', KEYS[i], ARGV[1], 'PX', ARGV[2])
  redis.call('SADD', KEYS[n + 1], ARGV[i + 2])
end
redis.call('PEXPIRE', KEYS[n + 1], tonumber(ARGV[2]) + 60000)
return conflicts
