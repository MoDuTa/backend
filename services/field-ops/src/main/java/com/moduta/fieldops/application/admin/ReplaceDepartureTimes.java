package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DEPARTURE_TIME_INVALID;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.admin.dto.AdminResult.DepartureTimes;
import java.sql.Types;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-04 재배치 출발 시간 설정·수정. */
@Service
@RequiredArgsConstructor
public class ReplaceDepartureTimes {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern HH_MM_PATTERN = Pattern.compile("^([01][0-9]|2[0-3]):[0-5][0-9]$");

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;
    private final DeploymentNames names;
    private final AssignmentAudit audit;

    @Transactional
    public DepartureTimes execute(@Nullable List<@Nullable String> rawTimes, String actor) {
        List<LocalTime> sortedTimes = parseAndValidate(rawTimes);
        List<String> formattedTimes =
                sortedTimes.stream().map(time -> time.format(HH_MM)).toList();

        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(current_schema() || ':relocation_departure_time', 0))")
                .query()
                .singleValue();

        OffsetDateTime savedAt = dbTime.now().atOffset(KST);

        List<String> previous = jdbc.sql("""
                select departure_time
                  from relocation_departure_time
                 order by departure_time asc
                """)
                .query((rs, idx) ->
                        rs.getObject("departure_time", LocalTime.class).format(HH_MM))
                .list();

        jdbc.sql("delete from relocation_departure_time").update();

        for (LocalTime time : sortedTimes) {
            jdbc.sql("""
                    insert into relocation_departure_time(departure_time, updated_by, created_at, updated_at)
                    values (:time, :updatedBy, :now, :now)
                    """)
                    .param("time", time, Types.TIME)
                    .param("updatedBy", actor)
                    .param("now", savedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }

        audit.record(actor, "DEPARTURE_TIMES", names.tenantId().orElseThrow().value(), previous, formattedTimes);

        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                select c.center_id, 1
                  from center_copy c
                 where c.use_status = 'ENABLED'
                    or exists (
                        select 1
                          from driver_session ds
                         where ds.center_id = c.center_id
                           and ds.status = 'ACTIVE'
                    )
                 order by c.center_id
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).update();

        return new DepartureTimes(formattedTimes, true, actor, savedAt);
    }

    private static List<LocalTime> parseAndValidate(@Nullable List<@Nullable String> rawTimes) {
        if (rawTimes == null || rawTimes.isEmpty()) {
            throw new BusinessException(FOP_DEPARTURE_TIME_INVALID);
        }
        TreeSet<LocalTime> unique = new TreeSet<>();
        for (String raw : rawTimes) {
            if (raw == null || !HH_MM_PATTERN.matcher(raw).matches()) {
                throw new BusinessException(FOP_DEPARTURE_TIME_INVALID);
            }
            LocalTime parsed = LocalTime.parse(raw, HH_MM);
            if (!unique.add(parsed)) {
                throw new BusinessException(FOP_DEPARTURE_TIME_INVALID);
            }
        }
        return List.copyOf(unique);
    }
}
