SET LOCAL lock_timeout = '5s';

COMMENT ON COLUMN ops_alert.source_key IS '정비 번호 또는 자전거 식별번호와 사유·순번의 조합. 입고 오류는 유효한 UUIDv7 입고 번호를 쓰고, 누락·형식 오류 시 원본 이벤트 번호를 쓴다. 이벤트 봉투의 지자체가 관할과 다르면 선택한 번호 앞에 FOREIGN:을 붙여 저장한다. 발행하는 업무 번호에는 접두어를 붙이지 않는다. [F-BIK-04·06·09]';
