package com.moduta.report.domain.closure;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-07 UnrecoveredChangeRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class UnrecoveredChangeRepositoryCustomImpl implements UnrecoveredChangeRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(String bikeNo, long changeSeq, boolean unrecovered, Instant changedAt) {
        return jdbc.sql("""
                INSERT INTO unrecovered_change (bike_no, change_seq, is_unrecovered, changed_at)
                VALUES (:bikeNo, :changeSeq, :unrecovered, :changedAt)
                ON CONFLICT (bike_no, change_seq) DO NOTHING
                """)
                .param("bikeNo", bikeNo)
                .param("changeSeq", changeSeq)
                .param("unrecovered", unrecovered)
                .param("changedAt", Timestamp.from(changedAt))
                .update();
    }
}
