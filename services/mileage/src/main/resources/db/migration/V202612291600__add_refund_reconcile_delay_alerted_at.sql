SET LOCAL lock_timeout = '5s';
-- D-MIL-48 환불 복구 대조가 1시간 넘게 끝나지 않을 때 지연 운영 경보(EV-COM-01)를 1회만 발행하기 위한 시각 기록
ALTER TABLE refund_reconcile
    ADD COLUMN delay_alerted_at timestamptz;
COMMENT ON COLUMN refund_reconcile.delay_alerted_at IS '대조가 1시간 넘게 끝나지 않아 지연 운영 경보를 요청한 시각 [F-MIL-11]';
