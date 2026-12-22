-- 고장(BREAKDOWN) 신고 세부 유형(sub_type)에 OTHER(기타) 허용
ALTER TABLE report
    DROP CONSTRAINT ck_report_type;

ALTER TABLE report
    ADD CONSTRAINT ck_report_type CHECK (
        report_type IN ('USAGE_RETURN','BREAKDOWN','LOSS','INQUIRY')
        AND (
            (report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type IN ('RETURN_ISSUE','UNLOCK_FAIL'))
            OR (report_type = 'BREAKDOWN' AND sub_type IS NOT NULL AND sub_type IN ('BRAKE','PEDAL','LOCK','OTHER'))
            OR (report_type IN ('LOSS','INQUIRY') AND sub_type IS NULL)
        )
    );
