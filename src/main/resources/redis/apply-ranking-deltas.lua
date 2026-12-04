-- KEYS: skins, capes, name changes, latest skins, built sentinel, applied marker
-- ARGV: latest limit, marker ttl seconds, then four sections that each start with their entry count:
--   skins (id, new owners, first sighting 0/1), capes (id, new owners),
--   name changes (pid, changes), latest skins (id, first seen epoch millis)
-- Returns 1 when applied, 0 when the batch was applied before, -1 when the rankings are not built.
if redis.call('EXISTS', KEYS[5]) == 0 then
	return -1
end
if redis.call('EXISTS', KEYS[6]) == 1 then
	return 0
end

local cursor = 3
local function take()
	local value = ARGV[cursor]
	cursor = cursor + 1
	return value
end

for _ = 1, tonumber(take()) do
	local id = take()
	local owners = tonumber(take())
	local firstSighting = take() == '1'
	if firstSighting then
		if owners >= 2 then
			redis.call('ZADD', KEYS[1], owners, id)
		end
	elseif redis.call('ZSCORE', KEYS[1], id) then
		redis.call('ZINCRBY', KEYS[1], owners, id)
	else
		redis.call('ZADD', KEYS[1], 1 + owners, id)
	end
end

for _ = 1, tonumber(take()) do
	local id = take()
	redis.call('ZINCRBY', KEYS[2], tonumber(take()), id)
end

for _ = 1, tonumber(take()) do
	local pid = take()
	redis.call('ZINCRBY', KEYS[3], tonumber(take()), pid)
end

local latestCount = tonumber(take())
for _ = 1, latestCount do
	local id = take()
	redis.call('ZADD', KEYS[4], tonumber(take()), id)
end
if latestCount > 0 then
	redis.call('ZREMRANGEBYRANK', KEYS[4], 0, -(tonumber(ARGV[1]) + 1))
end

redis.call('SET', KEYS[6], '1', 'EX', tonumber(ARGV[2]))
return 1
