SET LOCAL lock_timeout = '5s';

-- D-BIL-26 하루 한 번 대조가 이벤트 때문에 미뤄지지 않게 synced_at은 전체 대조를 마쳤을 때만 바꾼다.
COMMENT ON COLUMN policy_sync.synced_at IS '전체 대조를 마지막으로 마친 시각. 이벤트 반영과 한 지자체의 복구로는 바꾸지 않음 [F-BIL-14]';
