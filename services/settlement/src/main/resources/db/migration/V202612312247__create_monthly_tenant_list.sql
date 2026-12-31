-- D-SET-05, ERD 3.8. 지자체 목록을 모두 저장한 달만 남겨, 행이 없는 끝난 달은 달이 바뀌어도 다시 찾는다.
CREATE TABLE monthly_tenant_list (
    settlement_month                    date NOT NULL,
    saved_at                            timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_monthly_tenant_list PRIMARY KEY (settlement_month)
);
COMMENT ON TABLE monthly_tenant_list IS 'payment의 지자체 목록을 받아 월 정산을 모두 만든 정산월';
COMMENT ON COLUMN monthly_tenant_list.settlement_month IS '정산월. KST 그달 1일 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.saved_at IS 'payment의 지자체 목록에 있는 월 정산을 모두 만든 시각 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.created_at IS '생성 시각';
COMMENT ON COLUMN monthly_tenant_list.updated_at IS '최종 변경 시각';

ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_saved CHECK (
        (saved_at AT TIME ZONE 'Asia/Seoul')::date >= (settlement_month + INTERVAL '1 month')::date
    );  -- 끝나지 않은 달을 완료로 기록하지 못함

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON monthly_tenant_list
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
