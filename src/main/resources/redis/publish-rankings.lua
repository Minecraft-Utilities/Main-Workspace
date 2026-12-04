-- KEYS: four staging keys, the four live keys in the same order, built sentinel, applied marker of the batch
-- the rebuild was taken after
-- ARGV: marker ttl seconds
-- Moves the staged rankings into place in one step, so a reader never sees a half-built ranking.
for index = 1, 4 do
	if redis.call('EXISTS', KEYS[index]) == 1 then
		redis.call('RENAME', KEYS[index], KEYS[index + 4])
	else
		redis.call('DEL', KEYS[index + 4])
	end
end
redis.call('SET', KEYS[10], '1', 'EX', tonumber(ARGV[1]))
redis.call('SET', KEYS[9], '1')
return 1
