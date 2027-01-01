-- 기존 FIELD_OPS 이력과 허용 제약은 유지하고 현장 잔여 0건 날짜를 받던 함수를 교체한다.
DROP FUNCTION cutoffs_verified(varchar,date);

-- F-TNT-12 정리 확인 · D-TNT-51. 인계와 경로 전환 등 다른 철거 조건은 별도 확인한다.
CREATE FUNCTION cutoffs_verified(area varchar) RETURNS boolean LANGUAGE sql
SET search_path=central_tenant,pg_catalog AS $$
 SELECT count(*) FILTER (
   WHERE h.status='PASS' AND h.deadline_on=(t.cleanup_completed_at AT TIME ZONE 'Asia/Seoul')::date
 )=2
 FROM tenant t
 CROSS JOIN (VALUES ('MILEAGE','MILEAGE'), ('STATISTICS','RENTAL')) AS n(kind,target)
 CROSS JOIN LATERAL (
   SELECT status,deadline_on FROM decommission_check_history
   WHERE tenant_id=t.tenant_id AND check_type=n.kind AND target_key=n.target
   ORDER BY check_id DESC LIMIT 1
 ) h
 WHERE t.tenant_id=area AND t.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL;
$$;

COMMENT ON COLUMN decommission_check_history.target_key IS '필수 마감 대조 대상은 MILEAGE·RENTAL, FIELD_OPS는 과거 증빙 이력에만 남음. 이관 결과는 종료 건·기관·이관·서비스·업무별 키, 그 외 서비스 또는 인스턴스';
