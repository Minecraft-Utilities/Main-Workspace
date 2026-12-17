-- KEYS: the staging key of each ranking, then the live key of each ranking in the same order
-- Moves the staged rankings into place in one step, so a reader never sees a half-built ranking.
local count = #KEYS / 2
for index = 1, count do
	if redis.call('EXISTS', KEYS[index]) == 1 then
		redis.call('RENAME', KEYS[index], KEYS[count + index])
	else
		redis.call('DEL', KEYS[count + index])
	end
end
return 1
