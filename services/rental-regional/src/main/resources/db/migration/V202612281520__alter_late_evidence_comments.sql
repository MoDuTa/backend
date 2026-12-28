SET LOCAL lock_timeout = '5s';
-- D-RNT-152·190·191 실패 뒤 늦은 열림, 미실행 증명, 자리 다시 잡기의 기준에 맞춰 설명만 바꾼다
COMMENT ON COLUMN rent_request.device_key IS '첫 승인 때 서명을 확인한 단말 공개키(32바이트). 단말을 다른 자전거로 옮긴 뒤 온 이 대여의 사건을 알아보고(D-RNT-189), 이 단말의 응답과 상태 보고만 미실행 증명으로 쓰는 데 씀(D-RNT-190) [F-RNT-01·16]';
COMMENT ON COLUMN rent_request.decided_at IS '확정 또는 실패한 시각. 실패면 자전거의 bike_usage.state_changed_at에도 같은 값을 넣음(D-RNT-152). 실패 뒤 늦은 열림으로 확정되면 그 시각으로 바꿈 [F-RNT-02·08·16]';
COMMENT ON COLUMN rent_request.is_reoccupied IS '신고나 실패 뒤 중앙에 자리 다시 잡기를 요청했는지. 부르기 전에 true로 저장하고 자리 해제에 그대로 담음(D-RNT-191) [F-RNT-05·08·16·33]';
COMMENT ON COLUMN bike_usage.state_changed_at IS '이용 상태나 현재 대여소를 마지막으로 바꿔 저장한 시각. 늦은 미발견·회수 실패를 가리고(D-RNT-122), 실패한 대여의 늦은 열림을 확정할지 정하는 기준(D-RNT-152) [F-RNT-16·24·25]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 ''종류:자전거:날짜''(D-RNT-187), 실패 후 열림 증거는 ''종류:대여 요청 번호''(D-RNT-152) [F-RNT-15·16·22·30]';
