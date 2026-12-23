SET LOCAL lock_timeout = '5s';
-- ShedLock은 시간대 없는 UTC 시각을 쓴다(공통 API·DB 규격 10장). timestamptz면 접속마다 다른 시간대로 해석될 수 있다.
ALTER TABLE shedlock
    ALTER COLUMN lock_until TYPE timestamp USING lock_until AT TIME ZONE 'UTC',
    ALTER COLUMN locked_at TYPE timestamp USING locked_at AT TIME ZONE 'UTC';
