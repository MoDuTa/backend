SET LOCAL lock_timeout = '5s';

-- F-RNT-12. 관리자 대여·반납 내역은 이관 대여도 시작 시각의 역순으로 읽는다(D-RNT-215).
CREATE INDEX ix_mig_started ON migrated_rental (started_at DESC);
