ALTER TABLE migration_member
 ADD COLUMN retention_request_id varchar(40),
 ADD COLUMN retention_result varchar(24) CHECK (retention_result IN ('APPLIED','UNCHANGED','ALREADY_LINKED','ALREADY_CLOSED')),
 ADD COLUMN retention_notified_at timestamptz;
