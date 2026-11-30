-- Usernames are not capped at 16 characters, so the hold table must accept longer released names.
ALTER TABLE previous_username_checks ALTER COLUMN username TYPE VARCHAR(32);

-- V58 skipped released names longer than 16 characters; enqueue only those, since shorter names
-- may already have been checked and removed from the queue.
INSERT INTO previous_username_checks (username, due_at)
SELECT lower(previous_username), max(timestamp) + INTERVAL '37 days'
FROM username_change_events
WHERE previous_username IS NOT NULL AND length(previous_username) > 16
GROUP BY lower(previous_username)
ON CONFLICT (username) DO NOTHING;
