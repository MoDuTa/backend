package com.moduta.rental.regional.domain.beacon;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 대여소에 보낸 비콘 점검 필요(ERD 3.25). */
@Repository
@RequiredArgsConstructor
public class BeaconCheckNoticeRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * 보낸 것으로 남긴다. 다른 pod가 같은 것을 넣는 중이면 끝날 때까지 기다린다.
     *
     * @return 그 대여소에 그 기준일의 점검을 이미 보냈으면 종류가 달라도 false(D-RNT-156)
     */
    public boolean insertIfAbsent(BeaconSuspicion suspicion) {
        return jdbc.sql("""
                        INSERT INTO beacon_check_notice (station_id, check_date, fault_kind, case_count, evidence)
                        VALUES (:stationId, :checkDate, :faultKind, :caseCount, CAST(:evidence AS jsonb))
                        ON CONFLICT (station_id, check_date) DO NOTHING
                        """)
                        .param("stationId", suspicion.stationId())
                        .param("checkDate", suspicion.checkDate())
                        .param("faultKind", suspicion.faultKind().name())
                        .param("caseCount", suspicion.denials().size())
                        .param("evidence", json.writeValueAsString(suspicion.judgementIds()))
                        .update()
                == 1;
    }
}
