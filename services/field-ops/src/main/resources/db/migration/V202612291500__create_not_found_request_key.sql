-- F-FOP-08 E4. 미발견 보고 최초 Idempotency-Key 유실 후 복구에 사용한 새 키도 같은 보고에 연결한다.
CREATE TABLE not_found_request_key (
    driver_id                           varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    not_found_id                        varchar(40) NOT NULL,
    visit_id                            varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    memo                                varchar(300) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_not_found_request_key PRIMARY KEY (driver_id, request_key),
    CONSTRAINT fk_nf_req_key_report FOREIGN KEY (not_found_id)
        REFERENCES not_found_report (not_found_id) ON DELETE CASCADE,
    CONSTRAINT fk_nf_req_key_driver FOREIGN KEY (driver_id)
        REFERENCES driver (driver_id),
    CONSTRAINT ck_nf_req_key_value CHECK (
        char_length(request_key) >= 1
        AND bike_no ~ '^[0-9]{3}-[0-9]{6}$'
        AND char_length(memo) >= 5
    )
);

COMMENT ON TABLE not_found_request_key IS '미발견 보고 요청 고유값(최초 키·복구 키) 매핑';
COMMENT ON COLUMN not_found_request_key.driver_id IS '배송기사 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.request_key IS '기사 앱이 보낸 요청 고유값(최초 요청 또는 PROCESSING 복구 요청) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.not_found_id IS '연결된 미발견 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.visit_id IS '그 요청 고유값으로 보낸 방문 번호(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.bike_no IS '그 요청 고유값으로 보낸 자전거 식별번호(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.memo IS '그 요청 고유값으로 보낸 미발견 메모(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.created_at IS '생성 시각';

CREATE INDEX ix_nf_req_key_report ON not_found_request_key (not_found_id);

INSERT INTO not_found_request_key (driver_id, request_key, not_found_id, visit_id, bike_no, memo, created_at)
SELECT driver_id, request_key, not_found_id, visit_id, bike_no, memo, created_at
  FROM not_found_report
ON CONFLICT (driver_id, request_key) DO NOTHING;
