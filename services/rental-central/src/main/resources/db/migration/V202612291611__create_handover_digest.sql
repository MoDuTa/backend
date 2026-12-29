-- D-RNT-208 철거 전 인수 검증에서 나눠 받은 원본의 번호와 최종 차수를 마지막 묶음까지 담아 둔다
CREATE TABLE handover_digest (
    prev_tenant_id                      varchar(3) NOT NULL,
    end_applied_no                      bigint NOT NULL,
    verify_round                        integer NOT NULL,
    base_at                             timestamptz NOT NULL,
    ride_id                             varchar(40) NOT NULL,
    fee_revision                        integer NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_handover_digest PRIMARY KEY (prev_tenant_id, end_applied_no, verify_round, base_at, ride_id)
);
COMMENT ON TABLE handover_digest IS '인수 검증에서 나눠 받은 원본의 번호와 최종 차수. 대조를 확정하면 지움';
COMMENT ON COLUMN handover_digest.prev_tenant_id IS '이전 지자체 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.end_applied_no IS '운영 종료의 적용 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.verify_round IS '검증 차수 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.base_at IS '원본을 읽은 기준 시각. 원본을 다시 읽으면 바뀜 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.ride_id IS '대여 번호 또는 이관 대여의 이력 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.fee_revision IS '원본의 최종 차수. 이관 대여와 미확정은 0 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.created_at IS '생성 시각. 남은 행을 지우는 기준';
COMMENT ON COLUMN handover_digest.updated_at IS '최종 변경 시각';

ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_values CHECK (
        verify_round >= 1 AND fee_revision >= 0
    );  -- 값의 범위
ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_ride CHECK (
        left(ride_id, 3) = prev_tenant_id
    );  -- 번호 앞자리와 지자체 번호가 같음
ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_tenant CHECK (
        prev_tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON handover_digest
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
