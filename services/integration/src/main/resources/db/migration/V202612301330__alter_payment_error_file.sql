SET LOCAL lock_timeout = '5s';

ALTER TABLE exception_case
    DROP CONSTRAINT ck_exception_file_reference,
    ADD CONSTRAINT ck_exception_file_reference CHECK (
        (file_id IS NULL OR (file_kind IS NOT NULL AND nullif(btrim(file_id), '') IS NOT NULL))
        AND (line_no IS NULL OR (line_no > 0 AND file_kind IS NOT NULL))
        AND (line_no IS NULL
             OR file_kind NOT IN ('MEMBER','ACCOUNT','PASS','RENTAL','WALLET','PAYMENT','DROPPED') OR file_id IS NOT NULL)
    );
