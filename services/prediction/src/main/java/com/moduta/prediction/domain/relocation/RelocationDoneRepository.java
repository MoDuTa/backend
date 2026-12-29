package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 재배치 완료 기록(ERD 3.7). */
@Repository
@RequiredArgsConstructor
public class RelocationDoneRepository {

    private final JdbcClient jdbc;

    /** 방문 한 번에 한 행만 남긴다. 0이면 이미 남긴 것이다. */
    public int insertIfAbsent(RelocationDone relocation) {
        return jdbc.sql("""
                INSERT INTO relocation_done (visit_id, station_id, completed_at, deployed_qty, collected_qty)
                VALUES (:visitId, :stationId, :completedAt, :deployedQty, :collectedQty)
                ON CONFLICT (visit_id) DO NOTHING
                """)
                .param("visitId", relocation.visitId())
                .param("stationId", relocation.stationId())
                .param("completedAt", relocation.completedAt())
                .param("deployedQty", relocation.deployedQty())
                .param("collectedQty", relocation.collectedQty())
                .update();
    }

    public int deleteBefore(OffsetDateTime time) {
        return jdbc.sql("DELETE FROM relocation_done WHERE completed_at < :time")
                .param("time", time)
                .update();
    }
}
