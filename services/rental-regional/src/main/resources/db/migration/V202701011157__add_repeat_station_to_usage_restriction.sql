SET LOCAL lock_timeout = '5s';
-- D-RNT-244 LTE 반복 끊김이 어느 대여소에서 났는지 남겨 LTE 음영 의심을 센다
ALTER TABLE usage_restriction
    ADD COLUMN repeat_station_id varchar(40),
    ADD CONSTRAINT ck_restr_repeat CHECK (
        repeat_station_id IS NULL OR reason_type = 'LTE_FAULT'
    );  -- 반복 끊김의 대여소는 LTE 이상에만

COMMENT ON COLUMN usage_restriction.repeat_station_id IS 'LTE 반복 끊김이 된 LTE 이상 지정이면 그때의 현재 대여소. 반복 끊김이 아니거나 현재 대여소가 없었으면 NULL(D-RNT-244) [F-RNT-20]';
-- D-RNT-242·243 신호 끊김 표시와 장애 시작 시각을 정한 방법에 맞춰 설명만 바꾼다
COMMENT ON COLUMN bike_usage.is_signal_lost IS '신호 끊김 표시. 1분마다 계산해 달라진 것만 바꿈. 자동 분실은 이용 상태와 함께 켜고, 현장 작업과 발견은 끔(D-RNT-243) [F-RNT-13·20·31]';
COMMENT ON COLUMN comm_outage.started_at IS '시작 시각. 그때 끊긴 자전거들의 마지막 LTE 수신(그 뒤에 이용 상태나 현재 대여소가 바뀌었으면 바뀐 때) 가운데 가장 늦은 시각이고, 직전 장애의 ended_at보다 앞서지 않음(D-RNT-242). 알림 원인 번호에 씀 [F-RNT-20]';
