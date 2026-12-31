SET LOCAL lock_timeout = '5s';

-- D-BIL-24 결제 번호를 받으면 확인 횟수를 다시 센다. D-BIL-25 운영 경보 기준에 20분을 더한다.
COMMENT ON COLUMN purchase_order.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) [F-BIL-21]';
COMMENT ON COLUMN purchase_order.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN pass_refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN arrears_payment.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) [F-BIL-21]';
COMMENT ON COLUMN arrears_payment.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN diff_refund.operator_alerted_at IS '확인 10회나 20분을 넘겨 배정된 담당자에게 알린 시각. 한 번만. 배정 알림과 종류 코드를 달리해 보냄(notification은 같은 업무·배정 순서·종류를 한 건으로 봄) [F-BIL-21]';
COMMENT ON COLUMN diff_refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
