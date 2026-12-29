ALTER TABLE transfer_request
 ADD COLUMN waiting_retry_at timestamptz,
 ADD COLUMN waiting_retry_hash varchar(64),
 ADD COLUMN waiting_retry_count integer NOT NULL DEFAULT 0,
 ADD COLUMN account_received_at timestamptz,
 ADD CONSTRAINT ck_waiting_retry CHECK (waiting_retry_count>=0 AND ((waiting_retry_at IS NULL AND waiting_retry_hash IS NULL AND waiting_retry_count=0) OR (purpose='ACCOUNT' AND waiting_retry_at IS NOT NULL AND waiting_retry_hash IS NOT NULL AND waiting_retry_count>0)));
CREATE INDEX ix_waiting_retry ON transfer_request(waiting_retry_at) WHERE waiting_retry_at IS NOT NULL;
