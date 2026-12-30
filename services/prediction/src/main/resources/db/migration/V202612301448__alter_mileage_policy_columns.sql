SET LOCAL lock_timeout = '5s';
-- D-PRD-11·41 AI가 금액을 정한 대여소만 행을 두고, 보류한 대여소는 refresh_hold에 남긴다. 금액을 정한 정책과 버전을 대여소마다 남긴다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE mileage_policy
    DROP CONSTRAINT ck_mpol_values,
    DROP COLUMN policy_basis,
    ALTER COLUMN is_rent_paid SET NOT NULL,
    ALTER COLUMN rent_amount SET NOT NULL,
    ALTER COLUMN is_return_paid SET NOT NULL,
    ALTER COLUMN return_amount SET NOT NULL,
    ADD COLUMN policy varchar(40) NOT NULL,
    ADD COLUMN policy_version varchar(40) NOT NULL,
    ADD COLUMN policy_reason varchar(40),
    ADD CONSTRAINT ck_mpol_values CHECK (
        rent_amount >= 0 AND return_amount >= 0 AND is_rent_paid = (rent_amount > 0) AND is_return_paid = (return_amount > 0)
    );

COMMENT ON COLUMN mileage_policy.base_at IS '예측 기준 시각. 정책 순번·유효 구간은 그 회차의 마일리지 호출(refresh_call)에 있음 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.is_rent_paid IS '대여 지급 여부. 금액이 0보다 크면 참 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.rent_amount IS '대여 지급 금액(P). AI가 준 값 그대로 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.is_return_paid IS '반납 지급 여부. 금액이 0보다 크면 참 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.return_amount IS '반납 지급 금액(P). AI가 준 값 그대로 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.policy IS '금액을 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN mileage_policy.policy_version IS '그 정책이나 규칙의 버전 [F-PRD-05]';
COMMENT ON COLUMN mileage_policy.policy_reason IS '규칙으로 대체했을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
