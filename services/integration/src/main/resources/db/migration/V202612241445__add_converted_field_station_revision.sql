SET LOCAL lock_timeout = '5s';

-- F-ITG-04·13, API-ITG-11. 기존 변환 행은 정정 근거를 새로 승인할 때까지 그대로 유지한다.
ALTER TABLE converted_field
    ADD COLUMN station_identity_id varchar(40),
    ADD COLUMN effective_at timestamptz,
    ADD COLUMN approved_at timestamptz,
    ADD COLUMN supersedes_field_id varchar(40),
    ADD CONSTRAINT uq_conv_station_revision UNIQUE (field_id, station_identity_id, effective_at),
    ADD CONSTRAINT fk_conv_station_identity FOREIGN KEY (station_identity_id)
        REFERENCES asset_identity (identity_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_conv_station_previous FOREIGN KEY (supersedes_field_id, station_identity_id, effective_at)
        REFERENCES converted_field (field_id, station_identity_id, effective_at) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_conv_station_revision CHECK (
        (station_identity_id IS NULL AND effective_at IS NULL AND approved_at IS NULL AND supersedes_field_id IS NULL)
        OR (field_name = 'stationNo' AND station_identity_id IS NOT NULL AND effective_at IS NOT NULL
            AND row_id IS NULL AND (supersedes_field_id IS NULL OR supersedes_field_id <> field_id))
    );

COMMENT ON COLUMN converted_field.station_identity_id IS '공개 자료 번호 정정 대상인 기존 대여소 연결 [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.effective_at IS '공개 자료 번호 정정 적용 시작 시각 [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.approved_at IS '정정 승인 시각. 승인 전에는 NULL [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.supersedes_field_id IS '같은 연결·적용 시각에 대체하는 이전 정정 근거 번호 [F-ITG-04·13]';

CREATE INDEX ix_conv_station_revision ON converted_field (station_identity_id, effective_at DESC)
    WHERE station_identity_id IS NOT NULL AND approved_at IS NOT NULL;
