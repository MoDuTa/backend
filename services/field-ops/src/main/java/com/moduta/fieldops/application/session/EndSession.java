package com.moduta.fieldops.application.session;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SCAN_PENDING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SESSION_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_COMPLETED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.session.dto.SessionResult.Ended;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-05 배송기사 업무 세션 종료와 미착수 예정 작업 해제. */
@Service
@RequiredArgsConstructor
public class EndSession {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;

    private record DriverLoad(int normalLoad, int brokenLoad) {}

    private record SessionRow(
            String sessionId,
            String centerId,
            String status,
            @Nullable OffsetDateTime endedAt,
            @Nullable String endReason) {}

    @Transactional
    public Ended execute(String driverId, String sessionId) {
        var driver = jdbc.sql("""
                select normal_load, broken_load
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query(DriverLoad.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_SESSION_NOT_FOUND));

        var session = jdbc.sql("""
                select session_id, center_id, status, ended_at, end_reason
                  from driver_session
                 where session_id = :sessionId and driver_id = :driverId
                   for update
                """)
                .param("sessionId", sessionId)
                .param("driverId", driverId)
                .query((rs, idx) -> {
                    OffsetDateTime ended = rs.getObject("ended_at", OffsetDateTime.class);
                    return new SessionRow(
                            rs.getString("session_id"),
                            rs.getString("center_id"),
                            rs.getString("status"),
                            ended == null ? null : ended.withOffsetSameInstant(KST),
                            rs.getString("end_reason"));
                })
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_SESSION_NOT_FOUND));

        if ("ENDED".equals(session.status())) {
            String reason = session.endReason() == null ? "DRIVER" : session.endReason();
            OffsetDateTime endedAt = session.endedAt();
            if (endedAt == null) {
                throw new IllegalStateException("종료 세션에 종료 시각이 없습니다: " + sessionId);
            }
            String closeReason = "TENANT_ENDED".equals(reason) ? "TENANT_ENDED" : "SESSION_ENDED";
            int released = jdbc.sql("""
                    select count(*)
                      from visit
                     where session_id = :sessionId
                       and status = 'CANCELED'
                       and close_reason = :closeReason
                    """)
                    .param("sessionId", sessionId)
                    .param("closeReason", closeReason)
                    .query(Integer.class)
                    .single();
            return new Ended(
                    session.sessionId(), "ENDED", endedAt, reason, released, driver.normalLoad(), driver.brokenLoad());
        }

        // 열린 방문을 잠가 스캔 선저장과 방문 취소를 직렬화한다(D-FOP-35).
        jdbc.sql("""
                select visit_id
                  from visit
                 where session_id = ? and status in ('PLANNED', 'WORKING')
                 order by visit_id
                   for update
                """).param(sessionId).query(String.class).list();

        boolean hasWorkingVisit =
                jdbc.sql("""
                select exists (
                    select 1
                      from visit
                     where driver_id = ? and status = 'WORKING'
                )
                """).param(driverId).query(Boolean.class).single();
        if (hasWorkingVisit) {
            throw new BusinessException(FOP_VISIT_NOT_COMPLETED);
        }

        boolean hasPendingScan =
                jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where driver_id = :driverId and status = 'PROCESSING'
                ) or exists (
                    select 1
                      from not_found_report
                     where driver_id = :driverId and status = 'PROCESSING'
                )
                """).param("driverId", driverId).query(Boolean.class).single();
        if (hasPendingScan) {
            throw new BusinessException(FOP_SCAN_PENDING);
        }

        OffsetDateTime endedAt = dbTime.now().atOffset(KST);

        int closed = jdbc.sql("""
                update driver_session
                   set status = 'ENDED',
                       ended_at = :endedAt,
                       end_reason = 'DRIVER'
                 where session_id = :sessionId and status = 'ACTIVE'
                """)
                .param("endedAt", endedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("sessionId", sessionId)
                .update();
        if (closed != 1) {
            throw new IllegalStateException("활성 세션 종료 갱신 실패: " + sessionId);
        }

        // NF-FOP-02: 세션 종료 시 최신 앱 GPS를 함께 비우고, 적재량은 유지한다.
        jdbc.sql("""
                update driver
                   set active_session_id = null,
                       last_latitude = null,
                       last_longitude = null,
                       gps_updated_at = null
                 where driver_id = :driverId and active_session_id = :sessionId
                """).param("driverId", driverId).param("sessionId", sessionId).update();

        List<String> canceledVisits = jdbc.sql("""
                update visit
                   set status = 'CANCELED',
                       closed_at = :endedAt,
                       close_reason = 'SESSION_ENDED'
                 where session_id = :sessionId
                   and status = 'PLANNED'
                   and not exists (
                       select 1 from scan s where s.visit_id = visit.visit_id and s.status = 'PROCESSING'
                   )
                   and not exists (
                       select 1 from not_found_report nf where nf.visit_id = visit.visit_id and nf.status = 'PROCESSING'
                   )
                returning visit_id
                """)
                .param("endedAt", endedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("sessionId", sessionId)
                .query(String.class)
                .list();

        if (!canceledVisits.isEmpty()) {
            jdbc.sql("""
                    with tasks as (
                        update visit_task
                           set status = 'CANCELED',
                               closed_at = :endedAt
                         where visit_id in (:visits) and status = 'OPEN'
                        returning task_id
                    )
                    update task_bike
                       set status = 'RELEASED',
                           closed_at = :endedAt
                      from tasks
                     where task_bike.task_id = tasks.task_id
                       and task_bike.status = 'PENDING'
                    """)
                    .param("endedAt", endedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("visits", canceledVisits)
                    .update();
        }

        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                values (:centerId, 1)
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).param("centerId", session.centerId()).update();

        return new Ended(
                sessionId, "ENDED", endedAt, "DRIVER", canceledVisits.size(), driver.normalLoad(), driver.brokenLoad());
    }
}
