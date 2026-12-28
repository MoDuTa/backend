SET LOCAL lock_timeout = '5s';

-- D-FOP-05·34. 도입 전 재배치 운영 기준(API-FOP-14~16, EV-FOP-04) 제외에 따라 미사용 테이블을 삭제한다.
DROP TABLE relocation_baseline;
