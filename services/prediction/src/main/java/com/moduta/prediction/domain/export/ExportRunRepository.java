package com.moduta.prediction.domain.export;

import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** AI팀 자료 내보내기 기록(ERD 3.21). */
@Repository
@RequiredArgsConstructor
public class ExportRunRepository {

    private final JdbcClient jdbc;

    public int deleteBefore(LocalDate date) {
        return jdbc.sql("DELETE FROM export_run WHERE target_date < :date")
                .param("date", date)
                .update();
    }
}
