-- station의 idempotency_key와 같은 정의에 업무 테이블 하나를 더했다
CREATE TABLE idempotency_key (
    idempotency_key                     varchar(80) NOT NULL,
    api_id                              varchar(20) NOT NULL,
    actor_type                          varchar(10) NOT NULL,
    actor_id                            varchar(80) NOT NULL,
    request_hash                        varchar(64) NOT NULL,
    response_status                     integer,
    response_body                       jsonb,
    expires_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_idempotency_key PRIMARY KEY (api_id, actor_type, actor_id, idempotency_key)
);
ALTER TABLE idempotency_key
    ADD CONSTRAINT ck_idem_actor CHECK (actor_type IN ('USER', 'SERVICE')),
    ADD CONSTRAINT ck_idem_result CHECK (
        (response_status IS NULL AND response_body IS NULL)
        OR (response_status IS NOT NULL AND response_status BETWEEN 100 AND 599)
    );

CREATE TABLE probe (
    name varchar(40) NOT NULL
);

-- Flyway가 넣는 기본 행
CREATE TABLE probe_counter (counter_id integer PRIMARY KEY, last_issued integer NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
INSERT INTO probe_counter (counter_id, last_issued) VALUES (1, 0);
