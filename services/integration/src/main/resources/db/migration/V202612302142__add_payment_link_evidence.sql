SET LOCAL lock_timeout = '5s';

ALTER TABLE payment_check
    ADD COLUMN linked_hash varchar(64),
    ADD COLUMN checked_hash varchar(64),
    ADD CONSTRAINT ck_payment_link_evidence CHECK (checked_hash IS NULL OR linked_hash IS NOT NULL);
