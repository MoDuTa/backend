SET LOCAL lock_timeout = '5s';
-- F-RNT-15 이상 건을 확인 후 닫을 때 처리자와 함께 남기는 메모
ALTER TABLE anomaly
    ADD COLUMN close_memo varchar(500);

COMMENT ON COLUMN anomaly.close_memo IS '관리자가 확인 후 닫을 때 적은 메모. 적지 않았거나 다른 방법으로 닫았으면 NULL [F-RNT-15]';
