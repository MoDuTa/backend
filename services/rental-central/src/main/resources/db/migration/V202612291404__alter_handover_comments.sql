SET LOCAL lock_timeout = '5s';
-- D-RNT-202·203 철거 전 인수 검증의 불일치와 무효 기준을 정한 것에 맞춰 설명만 바꾼다
COMMENT ON COLUMN ride_history.is_end_received IS '대여 종료, 이관 대여 저장, 철거 전 상세 보존 가운데 하나로 내역을 받았는지. 요금만 먼저 온 행은 거짓이고 목록에 보이지 않음 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.mismatch_count IS '불일치 수. 최종 차수가 다른 건, 원본에 없는데 중앙에 있는 건, 회원 연결이 맞지 않는 건(D-RNT-202) [F-RNT-34]';
COMMENT ON COLUMN handover_verification.invalidated_at IS '검증을 무효로 한 시각. 원본이 바뀌었거나 회원과 연결된 건이 하나도 남지 않았을 때(D-RNT-203) [F-RNT-34]';
