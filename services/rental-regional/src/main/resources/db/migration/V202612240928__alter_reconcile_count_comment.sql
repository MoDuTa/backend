SET LOCAL lock_timeout = '5s';
-- D-RNT-116 운영 경보는 사본을 바꾸기 전에 원본과 다른 건수로 정한다. 설명만 바꾼다
COMMENT ON COLUMN copy_reconcile_log.changed_count IS '끝낸 대조에서 다시 받아 바꾼 건수. 운영 경보는 이 값이 아니라 버전을 비교한 건수로 정함 [F-RNT-26]';
