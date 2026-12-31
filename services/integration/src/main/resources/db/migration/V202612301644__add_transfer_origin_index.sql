SET LOCAL lock_timeout = '5s';

CREATE INDEX ix_tr_origin_all ON transfer_request (origin_id);
