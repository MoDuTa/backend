package com.moduta.fieldops.application.admin;

import com.moduta.fieldops.application.admin.dto.AdminResult.DepartureTimes;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-04 재배치 출발 시간 조회. */
@Service
@RequiredArgsConstructor
public class GetDepartureTimes {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public DepartureTimes execute() {
        List<Row> rows = jdbc.sql("""
                select departure_time, updated_by, updated_at
                  from relocation_departure_time
                 order by departure_time asc
                """)
                .query((rs, idx) -> new Row(
                        rs.getObject("departure_time", LocalTime.class),
                        rs.getString("updated_by"),
                        rs.getObject("updated_at", OffsetDateTime.class).withOffsetSameInstant(KST)))
                .list();
        if (rows.isEmpty()) {
            return new DepartureTimes(List.of(), false, null, null);
        }
        Row latest = rows.stream().max(Comparator.comparing(Row::updatedAt)).orElseThrow();
        List<String> departureTimes =
                rows.stream().map(row -> row.departureTime().format(HH_MM)).toList();
        return new DepartureTimes(departureTimes, true, latest.updatedBy(), latest.updatedAt());
    }

    private record Row(LocalTime departureTime, String updatedBy, OffsetDateTime updatedAt) {}
}
