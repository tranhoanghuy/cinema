-- Releases every seat recorded for the booking that it still holds (compare-and-delete).
-- KEYS[1]  booking index key    ARGV[1]  booking id
--                               ARGV[2]  seat key prefix, e.g. "cinetix:seat:{<showtimeId>}:"
-- Seat keys are built from the index; they share the index's {showtimeId} hash slot.
-- Returns the seat ids that were actually released.
local released = {}
for _, seatId in ipairs(redis.call('SMEMBERS', KEYS[1])) do
  local key = ARGV[2] .. seatId
  if redis.call('GET', key) == ARGV[1] then
    redis.call('DEL', key)
    table.insert(released, seatId)
  end
end
redis.call('DEL', KEYS[1])
return released
