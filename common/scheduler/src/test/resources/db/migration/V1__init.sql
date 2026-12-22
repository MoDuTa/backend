CREATE TABLE done (
    job varchar(40) NOT NULL
);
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
