-- D-SET-05, ERD 3.8. 확인할 달을 먼저 남겨, 월 정산을 모두 만들지 못한 달은 달이 바뀌어도 다시 찾는다.
CREATE TABLE monthly_tenant_list (
    settlement_month                    date NOT NULL,
    saved_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_monthly_tenant_list PRIMARY KEY (settlement_month)
);
COMMENT ON TABLE monthly_tenant_list IS '빠진 지자체를 확인할 정산월과, 월 정산을 모두 만든 시각';
COMMENT ON COLUMN monthly_tenant_list.settlement_month IS '정산월. KST 그달 1일 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.saved_at IS 'payment의 지자체 목록에 있는 월 정산을 모두 만든 시각. 비어 있으면 아직 모두 만들지 못함 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.created_at IS '생성 시각';
COMMENT ON COLUMN monthly_tenant_list.updated_at IS '최종 변경 시각';

ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_saved CHECK (
        (saved_at AT TIME ZONE 'Asia/Seoul')::date >= (settlement_month + INTERVAL '1 month')::date
    );  -- 끝나지 않은 달을 완료로 바꾸지 못함

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON monthly_tenant_list
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
