SET LOCAL lock_timeout = '5s';
-- D-RNT-189 옮긴 단말의 사건은 메시지를 보낸 자전거가 아니라 그 대여의 자전거로 저장한다. 설명만 바꾼다
COMMENT ON COLUMN device_event.bike_no IS '사건이 일어난 자전거. 소속이 맞는 대여의 사건이면 그 대여의 자전거, 대여 번호가 없거나 소속 오류면 메시지를 보낸 자전거(D-RNT-189) [F-RNT-16]';
