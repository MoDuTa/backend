package com.moduta.fieldops.application.status;

import com.moduta.fieldops.application.port.FieldStatusSource;
import com.moduta.fieldops.application.port.FieldStatusSource.FieldStatusSnapshot;
import com.moduta.fieldops.application.port.FieldStatusSource.OutsideRecoveryTarget;
import com.moduta.fieldops.application.port.FieldStatusSource.RecoveryReport;
import com.moduta.fieldops.application.port.FieldStatusSource.StationRecoveryTarget;
import com.moduta.fieldops.application.port.FieldStatusSource.StationStock;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-09 10분 현장 현황(API-RNT-39)과 회수 필요 신고(API-RPT-13) 조회·결합·사본 저장. */
@Service
@RequiredArgsConstructor
public class RefreshFieldStatus {
    private static final Logger log = LoggerFactory.getLogger(RefreshFieldStatus.class);
    private static final int MAX_REPORT_SUMMARY_LENGTH = 300;
    private static final String RECOVERY_LOCK_KEY = "field_ops_recovery_target";

    private final FieldStatusSource source;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public record RefreshResult(
            boolean succeeded,
            boolean applied,
            @Nullable OffsetDateTime baseAt,
            int updatedStations,
            int savedRecoveryTargets,
            @Nullable String failReason) {
        static RefreshResult failed(String reason) {
            return new RefreshResult(false, false, null, 0, 0, reason);
        }
    }

    private record CombinedTarget(
            String bikeNo,
            String locationType,
            @Nullable String stationId,
            String reason,
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude,
            @Nullable OffsetDateTime locatedAt,
            @Nullable String reportId,
            @Nullable String reportSummary) {}

    public RefreshResult execute() {
        FieldStatusSnapshot snapshot;
        try {
            snapshot = source.readFieldStatus();
        } catch (RuntimeException e) {
            log.warn("현장 현황(API-RNT-39) 조회 실패로 기존 사본 유지: {}", e.getMessage());
            return RefreshResult.failed("RENTAL_FAILED");
        }

        List<RecoveryReport> reports;
        try {
            reports = source.readRecoveryReports();
        } catch (RuntimeException e) {
            log.warn("회수 필요 신고(API-RPT-13) 조회 실패로 기존 사본 유지: {}", e.getMessage());
            return RefreshResult.failed("REPORT_FAILED");
        }

        Map<String, CombinedTarget> combinedTargets = combineTargets(snapshot, reports);

        return Objects.requireNonNull(tx.execute(status -> applySnapshot(snapshot, combinedTargets)));
    }

    private RefreshResult applySnapshot(FieldStatusSnapshot snapshot, Map<String, CombinedTarget> combinedTargets) {
        OffsetDateTime baseAt = snapshot.baseAt();
        jdbc.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(RECOVERY_LOCK_KEY)
                .query(Object.class)
                .optional();

        OffsetDateTime latestAppliedAt = jdbc.sql("""
                select max(ts) from (
                    select max(stock_as_of) as ts from station_status
                    union all
                    select max(snapshot_at) as ts from recovery_target
                ) latest
                """)
                .query((rs, idx) -> rs.getObject(1, OffsetDateTime.class))
                .optional()
                .orElse(null);

        Set<String> knownStations = new HashSet<>(jdbc.sql("select station_id from station_copy")
                .query(String.class)
                .list());

        int updatedStations = 0;
        for (StationStock stock : snapshot.stations()) {
            if (!knownStations.contains(stock.stationId())) {
                continue;
            }
            updatedStations += jdbc.sql("""
                    insert into station_status (station_id, available_count, stock_as_of)
                    values (:stationId, :availableCount, :stockAsOf)
                    on conflict (station_id) do update set
                        available_count = excluded.available_count,
                        stock_as_of = excluded.stock_as_of,
                        updated_at = now()
                    where station_status.stock_as_of < excluded.stock_as_of
                    """)
                    .param("stationId", stock.stationId())
                    .param("availableCount", stock.availableCount())
                    .param("stockAsOf", baseAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }

        int savedRecoveryTargets = 0;
        boolean recoveryUpdated = false;
        if (latestAppliedAt == null || latestAppliedAt.isBefore(baseAt)) {
            recoveryUpdated = true;
            for (CombinedTarget target : combinedTargets.values()) {
                savedRecoveryTargets += jdbc.sql("""
                        insert into recovery_target (
                            bike_no, location_type, station_id, reason,
                            last_latitude, last_longitude, location_checked_at,
                            report_id, report_summary, snapshot_at
                        ) values (
                            :bikeNo, :locationType, :stationId, :reason,
                            :latitude, :longitude, :locatedAt,
                            :reportId, :reportSummary, :snapshotAt
                        )
                        on conflict (bike_no) do update set
                            location_type = excluded.location_type,
                            station_id = excluded.station_id,
                            reason = excluded.reason,
                            last_latitude = excluded.last_latitude,
                            last_longitude = excluded.last_longitude,
                            location_checked_at = excluded.location_checked_at,
                            report_id = excluded.report_id,
                            report_summary = excluded.report_summary,
                            snapshot_at = excluded.snapshot_at,
                            updated_at = now()
                        where recovery_target.snapshot_at < excluded.snapshot_at
                        """)
                        .param("bikeNo", target.bikeNo())
                        .param("locationType", target.locationType())
                        .param("stationId", target.stationId(), Types.VARCHAR)
                        .param("reason", target.reason())
                        .param("latitude", target.latitude(), Types.NUMERIC)
                        .param("longitude", target.longitude(), Types.NUMERIC)
                        .param("locatedAt", target.locatedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("reportId", target.reportId(), Types.VARCHAR)
                        .param("reportSummary", target.reportSummary(), Types.VARCHAR)
                        .param("snapshotAt", baseAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .update();
            }
            jdbc.sql("delete from recovery_target where snapshot_at < :baseAt")
                    .param("baseAt", baseAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }

        boolean applied = updatedStations > 0 || recoveryUpdated;
        return new RefreshResult(true, applied, baseAt, updatedStations, savedRecoveryTargets, null);
    }

    private static Map<String, CombinedTarget> combineTargets(
            FieldStatusSnapshot snapshot, List<RecoveryReport> reports) {
        Map<String, RecoveryReport> latestReports = new HashMap<>();
        for (RecoveryReport report : reports) {
            latestReports.merge(report.bikeNo(), report, RefreshFieldStatus::pickLatest);
        }

        Map<String, CombinedTarget> combined = new LinkedHashMap<>();
        for (StationRecoveryTarget target : snapshot.stationTargets()) {
            RecoveryReport report = latestReports.get(target.bikeNo());
            combined.put(
                    target.bikeNo(),
                    new CombinedTarget(
                            target.bikeNo(),
                            "STATION",
                            target.stationId(),
                            target.reason(),
                            null,
                            null,
                            null,
                            report == null ? null : report.reportId(),
                            report == null ? null : truncateSummary(report.contentSummary())));
        }
        for (OutsideRecoveryTarget target : snapshot.outsideTargets()) {
            RecoveryReport report = latestReports.get(target.bikeNo());
            combined.put(
                    target.bikeNo(),
                    new CombinedTarget(
                            target.bikeNo(),
                            "OUTSIDE",
                            null,
                            target.reason(),
                            target.latitude(),
                            target.longitude(),
                            target.locatedAt(),
                            report == null ? null : report.reportId(),
                            report == null ? null : truncateSummary(report.contentSummary())));
        }
        return combined;
    }

    private static RecoveryReport pickLatest(RecoveryReport existing, RecoveryReport candidate) {
        int cmp = candidate.receivedAt().compareTo(existing.receivedAt());
        if (cmp > 0) {
            return candidate;
        }
        if (cmp == 0 && candidate.reportId().compareTo(existing.reportId()) > 0) {
            return candidate;
        }
        return existing;
    }

    private static String truncateSummary(String summary) {
        return summary.length() <= MAX_REPORT_SUMMARY_LENGTH
                ? summary
                : summary.substring(0, MAX_REPORT_SUMMARY_LENGTH);
    }
}
