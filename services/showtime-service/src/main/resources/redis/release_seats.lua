-- Releases the seats only where the hold still belongs to the booking (compare-and-delete).
-- KEYS[1..n]  seat keys            ARGV[1]       booking id
-- KEYS[n+1]   booking index key    ARGV[2..n+1]  seat ids (same order as KEYS)
-- Returns the seat ids that were actually released.
local n = #KEYS - 1
local released = {}
for i = 1, n do
  if redis.call('GET', KEYS[i]) == ARGV[1] then
    redis.call('DEL', KEYS[i])
    table.insert(released, ARGV[i + 1])
  end
  redis.call('SREM', KEYS[n + 1], ARGV[i + 1])
end
return released
