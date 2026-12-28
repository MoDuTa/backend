-- F-TNT-17 지역 서비스 배포 결과 반영, F-TNT-19 운영 중지·종료 예정 적용
ALTER TABLE infrastructure_job
  ADD COLUMN recovery_notified_at timestamptz,
  ADD COLUMN cancel_requested_at timestamptz,
  ADD CONSTRAINT ck_infrastructure_job_deploy_only CHECK (job_type='DEPLOY' OR (recovery_notified_at IS NULL AND cancel_requested_at IS NULL));
COMMENT ON COLUMN infrastructure_job.recovery_notified_at IS '해당 배포에서 처음 수신한 EV-INF-02의 장애 해소 시각(recoveredAt). 실패 결과보다 먼저 와도 보관';
COMMENT ON COLUMN infrastructure_job.cancel_requested_at IS '해당 배포의 첫 중단 요청 시각. 중단 회신 전에도 재배포 차단';
