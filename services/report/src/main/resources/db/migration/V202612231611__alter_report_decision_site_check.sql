SET LOCAL lock_timeout = '5s';
-- D-RPT-25 반납 보정 결정에도 현장 확인 시각을 선택으로 저장한다. 조건을 넓히기만 하므로 있던 행은 그대로 맞는다
ALTER TABLE report_decision
    DROP CONSTRAINT ck_decision_site;
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_site CHECK (
        (decision = 'SITE_CHECK') = (site_result IS NOT NULL) AND (site_result IS NULL OR site_result IN ('NO_CHANGE','NOT_FOUND','RELOCATED')) AND (site_result IS NULL OR site_result = 'NO_CHANGE' OR site_checked_at IS NOT NULL) AND (site_checked_at IS NULL OR site_result IS NOT NULL OR (handling_method IS NOT NULL AND handling_method = 'RETURN_CORRECTION')) AND (site_station_id IS NOT NULL) = (site_result IS NOT NULL AND site_result = 'RELOCATED')
    );  -- 현장 확인 결정에만 결과가 있음. 미발견·위치 정정에는 확인 시각이, 위치 정정에는 대여소가 있음. 반납 보정에는 확인 시각만 선택으로 있음(D-RPT-25)

COMMENT ON COLUMN report_decision.site_checked_at IS '현장 확인 시각. 반납 보정에서는 선택(D-RPT-25) [F-RPT-03]';
