SET LOCAL lock_timeout = '5s';

COMMENT ON COLUMN reason_change.origin_ref IS '미회수 전환에만 받는 대여 번호, 결정 이력 번호 또는 보고 번호 [F-BIK-06]';
