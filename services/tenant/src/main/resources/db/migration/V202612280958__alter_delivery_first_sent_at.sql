-- F-TNT-20 지역 대여 사본 저장 확인. 공통 아웃박스는 재전송 시 sent_at을 비운다.
ALTER TABLE status_delivery_ack ADD COLUMN first_sent_at timestamptz;
COMMENT ON COLUMN status_delivery_ack.first_sent_at IS 'EV-TNT-02 최초 발행 성공 시각';
