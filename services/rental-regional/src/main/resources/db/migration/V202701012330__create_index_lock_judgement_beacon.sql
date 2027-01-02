SET LOCAL lock_timeout = '5s';

-- D-RNT-249. 비콘 이상 의심과 단말 비콘 인식 이상을 셀 잠금을 판정한 시각으로 찾는다.
-- 이 잠금에는 대여소가 없고 자전거를 모른 채 하루치를 읽으므로, 대여소와 자전거로 시작하던 색인을 바꾼다.
DROP INDEX ix_judge_station;
DROP INDEX ix_judge_bike;
CREATE INDEX ix_judge_beacon ON lock_judgement (judged_at)
    WHERE deny_reason IN ('NO_BEACON','BEACON_UNKNOWN');
