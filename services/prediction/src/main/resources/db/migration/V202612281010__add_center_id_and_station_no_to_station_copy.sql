SET LOCAL lock_timeout = '5s';
-- D-PRD-33 대여소의 담당 센터와 D-PRD-23 대여소 공개 자료 번호를 대여소 사본에 더한다. 값은 다음 예측 갱신과 내보내기가 채운다
ALTER TABLE station_copy
    ADD COLUMN center_id varchar(40),
    ADD COLUMN station_no text;

COMMENT ON COLUMN station_copy.center_id IS '담당 센터 번호. field-ops가 정함. API-FOP-40의 센터별 담당 대여소 목록으로 맞추고, 모르면 NULL(D-PRD-33) [F-PRD-01·05·08]';
COMMENT ON COLUMN station_copy.station_no IS '대여소 공개 자료 번호. API-ITG-11의 stationNo. 확인된 번호가 없으면 NULL. 대여소 기준정보 파일에만 씀(D-PRD-23) [F-PRD-08]';
