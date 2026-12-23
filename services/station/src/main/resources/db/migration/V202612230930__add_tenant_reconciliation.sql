-- F-STN-12 같은 지역의 모든 인스턴스가 재확인 필요 여부를 공유한다.
ALTER TABLE tenant_snapshot
    ADD COLUMN needs_reconciliation boolean NOT NULL DEFAULT false,
    ADD COLUMN reconciliation_version bigint NOT NULL DEFAULT 0;

COMMENT ON COLUMN tenant_snapshot.needs_reconciliation IS '지자체 상태 원본 대조를 마칠 때까지 자산 변경 보류';
COMMENT ON COLUMN tenant_snapshot.reconciliation_version IS '재확인 요청마다 증가. 앞서 시작한 원본 조회가 새 요청을 해제하지 못하게 한다';
