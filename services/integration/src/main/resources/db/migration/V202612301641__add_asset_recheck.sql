SET LOCAL lock_timeout = '5s';

CREATE FUNCTION schedule_asset_recheck() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $recheck$
BEGIN
    PERFORM 1 FROM asset_submission WHERE submission_id = NEW.target_ref FOR UPDATE;
    UPDATE asset_submission SET next_attempt_at = clock_timestamp()
     WHERE submission_id = NEW.target_ref AND status = 'HELD' AND next_attempt_at IS NULL
       AND EXISTS (SELECT FROM tenant_state WHERE singleton_id = 1 AND status = 'ENDED')
       AND NOT EXISTS (SELECT FROM exception_case WHERE target_kind = 'SUBMISSION'
           AND target_ref = NEW.target_ref AND error_class = 'ITG_ASSET_RESULT_CONFLICT'
           AND resolved_at IS NULL);
    RETURN NEW;
END;
$recheck$;
CREATE TRIGGER trg_asset_recheck AFTER UPDATE OF resolved_at ON exception_case
    FOR EACH ROW WHEN (OLD.resolved_at IS NULL AND NEW.resolved_at IS NOT NULL
        AND NEW.action_status = 'RESOLVED' AND NEW.target_kind = 'SUBMISSION'
        AND NEW.error_class = 'ITG_ASSET_RESULT_CONFLICT')
    EXECUTE FUNCTION schedule_asset_recheck();
