package com.moduta.rental.regional.domain.anomaly;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 관리자 예외 목록. 이관된 대여 요청과 이상 건을 한 순서로 읽는다. */
@Repository
@RequiredArgsConstructor
public class ExceptionQueryRepository {

    private static final TypeReference<Map<String, Object>> EVIDENCE = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 생긴 순서로 읽는다. 이상 건의 종류로 거르면 이관된 대여 요청은 넣지 않는다(D-RNT-224). */
    public List<ExceptionItem> find(ExceptionFilter filter, @Nullable ExceptionKey after, int limit) {
        @Nullable AnomalyType anomalyType = filter.anomalyType();
        String requests = requests(filter.status());
        String anomalies = anomalies(filter.status());
        if (filter.kind() == ExceptionKind.ESCALATED_REQUEST) {
            if (anomalyType != null) {
                return List.of();
            }
            return find(requests, filter, after, limit);
        }
        if (filter.kind() == ExceptionKind.ANOMALY || anomalyType != null) {
            return find(anomalies, filter, after, limit);
        }
        return find(requests + " UNION ALL " + anomalies, filter, after, limit);
    }

    private List<ExceptionItem> find(String sources, ExceptionFilter filter, @Nullable ExceptionKey after, int limit) {
        @Nullable AnomalyType anomalyType = filter.anomalyType();
        return jdbc.sql("SELECT * FROM (" + sources + ") e ORDER BY occurred_at, exception_id LIMIT :limit")
                .param("startsAt", filter.startsAt())
                .param("endsBefore", filter.endsBefore())
                .param("anomalyType", anomalyType == null ? null : anomalyType.name())
                .param("afterAt", after == null ? null : after.occurredAt())
                .param("afterId", after == null ? null : after.exceptionId())
                .param("limit", limit)
                .query((rs, row) -> toItem(rs, filter.status()))
                .list();
    }

    /** 상태 조건은 이관 시각의 부분 색인을 쓰도록 값이 아니라 문장으로 넣는다. */
    private static String requests(ExceptionStatus status) {
        return """
            (SELECT 'ESCALATED_REQUEST' AS kind, r.rent_request_id AS exception_id,
                    CAST(NULL AS varchar) AS anomaly_type, r.bike_no, r.station_id, CAST(NULL AS varchar) AS related_id,
                    CAST(NULL AS text) AS evidence, r.escalated_at AS occurred_at,
                    CASE WHEN r.status <> 'PENDING_UNLOCK' THEN coalesce(r.decided_by, 'SYSTEM') END AS closed_by,
                    r.decided_at AS closed_at
             FROM rent_request r
             WHERE r.status %s 'PENDING_UNLOCK' AND r.escalated_at IS NOT NULL
               AND r.escalated_at >= :startsAt AND r.escalated_at < :endsBefore
               AND (CAST(:afterAt AS timestamptz) IS NULL OR (r.escalated_at, r.rent_request_id) > (:afterAt, :afterId))
             ORDER BY r.escalated_at, r.rent_request_id
             LIMIT :limit)
            """.formatted(status == ExceptionStatus.OPEN ? "=" : "<>");
    }

    private static String anomalies(ExceptionStatus status) {
        return """
            (SELECT 'ANOMALY' AS kind, a.anomaly_id AS exception_id, a.anomaly_type, a.bike_no, a.station_id,
                    a.related_id, CAST(a.evidence AS text) AS evidence, a.occurred_at, a.closed_by, a.closed_at
             FROM anomaly a
             WHERE a.status = '%s' AND a.occurred_at >= :startsAt AND a.occurred_at < :endsBefore
               AND (CAST(:anomalyType AS varchar) IS NULL OR a.anomaly_type = :anomalyType)
               AND (CAST(:afterAt AS timestamptz) IS NULL OR (a.occurred_at, a.anomaly_id) > (:afterAt, :afterId))
             ORDER BY a.occurred_at, a.anomaly_id
             LIMIT :limit)
            """.formatted(status);
    }

    private ExceptionItem toItem(ResultSet rs, ExceptionStatus status) throws SQLException {
        String anomalyType = rs.getString("anomaly_type");
        String evidence = rs.getString("evidence");
        return ExceptionItem.builder()
                .kind(ExceptionKind.valueOf(rs.getString("kind")))
                .exceptionId(rs.getString("exception_id"))
                .anomalyType(anomalyType == null ? null : AnomalyType.valueOf(anomalyType))
                .bikeNo(rs.getString("bike_no"))
                .stationId(rs.getString("station_id"))
                .relatedId(rs.getString("related_id"))
                .evidence(evidence == null ? null : json.readValue(evidence, EVIDENCE))
                .status(status)
                .occurredAt(rs.getObject("occurred_at", OffsetDateTime.class))
                .closedBy(rs.getString("closed_by"))
                .closedAt(rs.getObject("closed_at", OffsetDateTime.class))
                .build();
    }
}
