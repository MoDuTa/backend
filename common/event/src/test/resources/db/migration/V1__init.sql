-- bike의 공통 테이블과 같은 정의에 업무 테이블 하나를 더했다
CREATE TABLE outbox_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(60) NOT NULL,
    schema_version                      integer NOT NULL,
    topic                               varchar(120) NOT NULL,
    message_key                         varchar(80) NOT NULL,
    tenant_id                           varchar(3),
    payload                             jsonb NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    status                              varchar(20) NOT NULL,
    attempt_count                       integer NOT NULL,
    next_attempt_at                     timestamptz,
    sent_at                             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_outbox_event PRIMARY KEY (event_id)
);
ALTER TABLE outbox_event
    ADD CONSTRAINT ck_outbox_tenant CHECK (tenant_id ~ '^[0-9]{3}$'),
    ADD CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    ADD CONSTRAINT ck_outbox_attempts CHECK (attempt_count >= 0);
CREATE TABLE processed_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(60) NOT NULL,
    processed_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status = 'PENDING';

CREATE TABLE probe (
    name varchar(40) NOT NULL
);
