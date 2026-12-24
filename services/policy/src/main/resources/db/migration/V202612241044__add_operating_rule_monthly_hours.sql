SET LOCAL lock_timeout = '5s';

-- D-POL-12 신규 대여 월별 운영시간과 휴무. 월 오름차순으로 보관해 같은 달을 중복 지정하지 않는다.
CREATE FUNCTION valid_monthly_operating_hours(hours jsonb) RETURNS boolean
LANGUAGE plpgsql IMMUTABLE STRICT SET search_path = pg_catalog AS $$
DECLARE
  slot jsonb;
  previous_month integer := 0;
BEGIN
  IF jsonb_typeof(hours) <> 'array' THEN RETURN false; END IF;
  IF jsonb_array_length(hours) > 12 THEN RETURN false; END IF;
  FOR slot IN SELECT value FROM jsonb_array_elements(hours) LOOP
    IF jsonb_typeof(slot) <> 'object' THEN RETURN false; END IF;
    IF jsonb_typeof(slot->'month') IS DISTINCT FROM 'number'
       OR slot->>'month' !~ '^([1-9]|1[0-2])$' THEN
      RETURN false;
    END IF;
    IF slot ? 'isClosed' THEN
      IF slot - 'month' <> '{"isClosed":true}'::jsonb THEN RETURN false; END IF;
    ELSIF slot - ARRAY['month', 'startTime', 'endTime'] <> '{}'::jsonb
       OR jsonb_typeof(slot->'startTime') IS DISTINCT FROM 'string'
       OR jsonb_typeof(slot->'endTime') IS DISTINCT FROM 'string'
       OR slot->>'startTime' !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
       OR slot->>'endTime' !~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'
       OR slot->>'startTime' = slot->>'endTime' THEN
      RETURN false;
    END IF;
    IF (slot->>'month')::integer <= previous_month THEN RETURN false; END IF;
    previous_month := (slot->>'month')::integer;
  END LOOP;
  RETURN true;
END;
$$;

-- D-POL-12 기존 버전과 이전 코드가 생성하는 버전에는 모든 달의 시간 제한이 없다.
ALTER TABLE operating_rule
  ADD COLUMN monthly_operating_hours jsonb DEFAULT '[]'::jsonb,
  ADD CONSTRAINT ck_operating_rule_hours_present CHECK (monthly_operating_hours IS NOT NULL) NOT VALID,
  ADD CONSTRAINT ck_operating_rule_monthly_hours CHECK (valid_monthly_operating_hours(monthly_operating_hours)) NOT VALID;

COMMENT ON TABLE operating_rule IS '정책별 수치 규칙과 월별 운영시간 · F-POL-01, F-POL-02, F-POL-06, F-POL-07, F-POL-08, F-POL-10, F-POL-11, F-POL-14, F-POL-17 · D-POL-04 · D-POL-08 · D-POL-12 · D-POL-13 · D-POL-18';
COMMENT ON COLUMN operating_rule.monthly_operating_hours IS '신규 대여 월별 운영시간·휴무. 한국 시간, 시작 포함·종료 제외, isClosed=true는 해당 월 휴무, 미설정 월은 24시간 운영';
