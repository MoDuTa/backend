-- D-FOP-05·37. F-FOP-12 제거와 예정 출발 시각 기준 ETA 설명을 visit 컬럼 주석에 맞춘다.
COMMENT ON COLUMN visit.visit_id IS '방문 번호. field-ops가 발급. EV-FOP-01의 메시지 키 [F-FOP-03·06~09]';
COMMENT ON COLUMN visit.eta_at IS '도착 예정 시각. 기준 시작 시각(세션의 scheduled_departure_at 이전이고 현 세션에 작업 중·완료 방문이 없으면 scheduled_departure_at, 그 외에는 현재 시각)에 직선 거리 × 1.3과 트럭 이동 속도, 앞 방문 순서, 진행 중인 작업의 잔여 시간, 앞 방문지의 상하차 시간을 더해 계산(D-FOP-27·37). 계산할 수 없으면 NULL [F-FOP-09·13]';
COMMENT ON COLUMN visit.closed_at IS '완료·건너뜀·취소 시각. 완료면 EV-FOP-01의 완료 시각 [F-FOP-04·06~10]';
COMMENT ON COLUMN visit.collected_qty IS '이 방문에서 확정한 정상 회수 대수. EV-FOP-01의 정상 수거 확정 대수(D-FOP-25) [F-FOP-04·07]';
COMMENT ON COLUMN visit.deployed_qty IS '이 방문에서 확정한 정상 배치 대수(센터에서 실어 온 것 포함, 미배치 최초 거치 제외) [F-FOP-04·07]';
COMMENT ON COLUMN visit.is_relocation_counted IS '완료 재배치 1건으로 세는 방문. EV-FOP-01을 보낸 방문 [F-FOP-04·07]';
