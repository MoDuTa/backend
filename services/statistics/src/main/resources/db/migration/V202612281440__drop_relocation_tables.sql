SET LOCAL lock_timeout = '5s';

-- D-STT-21. 통계 재배치 실적·절감 효과 집계(F-STT-02) 제외에 따라 미사용 테이블 3개를 삭제한다.
DROP TABLE reflected_visit;
DROP TABLE relocation_daily;
DROP TABLE relocation_standard;
