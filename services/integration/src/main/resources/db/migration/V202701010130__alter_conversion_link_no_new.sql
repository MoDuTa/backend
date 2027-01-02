SET LOCAL lock_timeout = '5s';
ALTER TABLE conversion DROP CONSTRAINT ck_conversion_link,
    ADD CONSTRAINT ck_conversion_link CHECK (status IN ('READY','NO_NEW') OR submission_id IS NULL);
