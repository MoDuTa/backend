SET LOCAL lock_timeout = '5s';
ALTER TABLE migration_file DROP CONSTRAINT ck_migration_file_kind,
    ADD CONSTRAINT ck_migration_file_kind CHECK (kind IN ('MEMBER','ACCOUNT','PASS','RENTAL','WALLET','DROPPED','PAYMENT'));
ALTER TABLE item_origin DROP CONSTRAINT ck_item_origin_kind,
    ADD CONSTRAINT ck_item_origin_kind CHECK (kind IN ('PASS','RENTAL','WALLET','PAYMENT'));
CREATE UNIQUE INDEX uq_item_payment ON item_origin(legacy_org_id,source_system_id,source_item_id) WHERE kind='PAYMENT';
ALTER TABLE transfer_request DROP CONSTRAINT ck_transfer_request_purpose,
    ADD CONSTRAINT ck_transfer_request_purpose CHECK (purpose IN ('ACCOUNT','MEMBER_CLOSE','PASS','RENTAL','WALLET','CORRECTION','PAYMENT'));
CREATE UNIQUE INDEX uq_payment_request ON transfer_request(item_id) WHERE purpose='PAYMENT' AND status NOT IN ('REJECTED','ENDED');
ALTER TABLE exception_case DROP CONSTRAINT ck_exception_file,
    ADD CONSTRAINT ck_exception_file CHECK (file_kind IN ('MEMBER','ACCOUNT','PASS','RENTAL','WALLET','DROPPED','STATION','BIKE','BEACON','MAPPING','PUBLIC','PAYMENT'));
