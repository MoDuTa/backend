SET LOCAL lock_timeout = '5s';

-- F-RNT-17 E7. 같은 대여 요청의 보고는 한 번
CREATE UNIQUE INDEX uq_sigrep_request ON signature_mismatch_report (rent_request_id);
