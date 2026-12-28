-- D-FOP-37. 지자체별 배송기사 재배치 작업 출발 시간(KST HH:mm, 하루 복수 설정).
CREATE TABLE relocation_departure_time (
    departure_time                      time NOT NULL,
    updated_by                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_departure_time PRIMARY KEY (departure_time),
    CONSTRAINT ck_dep_time CHECK (
        EXTRACT(SECOND FROM departure_time) = 0
    )
);

COMMENT ON TABLE relocation_departure_time IS '지자체가 설정한 배송기사 재배치 작업 출발 시간 하나';
COMMENT ON COLUMN relocation_departure_time.departure_time IS '재배치 작업 출발 시간(KST HH:mm:00). 하루 복수 설정 [F-FOP-04·05·06·09]';
COMMENT ON COLUMN relocation_departure_time.updated_by IS '마지막으로 설정·수정한 관리자 계정 번호 [F-FOP-04]';
COMMENT ON COLUMN relocation_departure_time.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_departure_time.updated_at IS '최종 변경 시각';

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_departure_time
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
