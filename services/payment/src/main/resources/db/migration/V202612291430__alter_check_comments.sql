-- 거래 없음으로 끝낸 결제의 재조회(Payment D-PAY-25)와 운영 경보 기준(D-PAY-13·20)을 주석에 맞춘다
COMMENT ON COLUMN payment.check_count IS '거래 조회 확인 횟수. 거래 없음으로 끝낸 뒤의 재조회도 이어서 셈 [F-PAY-07]';
COMMENT ON COLUMN payment.late_check_at IS '거래 없음으로 실패를 확정한 결제를 한 번 더 조회할 시각. 응답이 없으면 다음 재조회 시각으로 미루고, 조회를 마치면 NULL [F-PAY-07]';
COMMENT ON COLUMN payment.ops_alerted_at IS '확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-PAY-07]';
COMMENT ON COLUMN refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.ops_alerted_at IS '결과를 모른 채 확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시(D-PAY-20) [F-PAY-07]';
