package com.moduta.fieldops.application.scan;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BIKE_NOT_CARRIED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BIKE_OTHER_TENANT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BIKE_SCAN_PENDING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BROKEN_BIKE_NOT_DEPLOYABLE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_CENTER_MISMATCH;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_LOAD_LIMIT_EXCEEDED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_OTHER_VISIT_WORKING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SCAN_KEY_CONFLICT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SESSION_NOT_ACTIVE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_TASK_BIKE_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_CANCELED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_FOUND;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.port.CenterIntakeEvents;
import com.moduta.fieldops.application.port.RelocationEvents;
import com.moduta.fieldops.application.port.RelocationEvents.Completed;
import com.moduta.fieldops.application.port.RentalScanPort.FaultReply;
import com.moduta.fieldops.application.port.RentalScanPort.IntakeReply;
import com.moduta.fieldops.application.port.RentalScanPort.ScanReply;
import com.moduta.fieldops.application.scan.dto.ScanCommand;
import com.moduta.fieldops.application.scan.dto.ScanResult;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** S1·F-FOP-07·F-FOP-08·F-FOP-11 QR 스캔 선저장·멱등 검증·조건부 정리 원장. */
@Component
@RequiredArgsConstructor
public class ScanLedger {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern BIKE_NO_PATTERN = Pattern.compile("^[0-9]{3}-[0-9]{6}$");
    private static final BigDecimal MIN_LAT = BigDecimal.valueOf(-90);
    private static final BigDecimal MAX_LAT = BigDecimal.valueOf(90);
    private static final BigDecimal MIN_LON = BigDecimal.valueOf(-180);
    private static final BigDecimal MAX_LON = BigDecimal.valueOf(180);
    private static final Set<String> SUPPORTED_RECONCILE_TYPES = Set.of(
            "NORMAL_COLLECT",
            "NORMAL_DEPLOY",
            "FIRST_DOCK",
            "RECOVER",
            "CENTER_LOAD",
            "CENTER_UNLOAD",
            "CENTER_INTAKE",
            "DIRECT_INTAKE",
            "FAULT_FOUND");

    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final DatabaseTime dbTime;
    private final BusinessNumbers numbers;
    private final RelocationEvents relocationEvents;
    private final CenterIntakeEvents centerIntakeEvents;

    public record PendingScan(
            String scanId,
            String driverId,
            String scanType,
            String bikeNo,
            @Nullable String visitId,
            @Nullable String taskId,
            @Nullable String stationId,
            @Nullable String centerId,
            @Nullable String intakeId,
            @Nullable String faultNote,
            OffsetDateTime scannedAt) {}

    public record Prepared(
            @Nullable ScanResult settled, @Nullable PendingScan pending) {
        public static Prepared alreadySettled(ScanResult result) {
            return new Prepared(result, null);
        }

        public static Prepared needsCall(PendingScan pending) {
            return new Prepared(null, pending);
        }
    }

    private record DriverRow(
            String driverId,
            @Nullable String centerId,
            @Nullable String activeSessionId,
            int normalLoad,
            int brokenLoad,
            int pendingLoad) {}

    private record VisitRow(
            String visitId,
            String centerId,
            String placeType,
            @Nullable String stationId,
            String status,
            int collectedQty,
            int deployedQty) {}

    private record CarriedRow(String driverId, String loadType) {}

    private record ClosureRow(@Nullable Long closureAppliedNo) {}

    private record ScanRow(
            String scanId,
            String driverId,
            String scanType,
            String bikeNo,
            String status,
            @Nullable String visitId,
            @Nullable String taskId,
            @Nullable String stationId,
            @Nullable String centerId,
            @Nullable String intakeId,
            @Nullable String loadType,
            boolean isInspection,
            boolean isReclassified,
            @Nullable String failCode,
            @Nullable String rentalStationStatus,
            @Nullable String faultNote,
            OffsetDateTime scannedAt,
            @Nullable OffsetDateTime settledAt) {}

    public void validateInput(ScanCommand cmd, Set<String> allowedTypes) {
        if (!UUID_PATTERN.matcher(cmd.scanId()).matches()
                || !allowedTypes.contains(cmd.scanType())
                || !BIKE_NO_PATTERN.matcher(cmd.bikeNo()).matches()) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        String ownTenant = names.tenantId().orElseThrow().value();
        if (!cmd.bikeNo().startsWith(ownTenant + "-")) {
            throw new BusinessException(FOP_BIKE_OTHER_TENANT);
        }
        if ((cmd.deviceLatitude() == null) != (cmd.deviceLongitude() == null)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        if (cmd.deviceLatitude() != null && cmd.deviceLongitude() != null) {
            if (cmd.deviceLatitude().compareTo(MIN_LAT) < 0
                    || cmd.deviceLatitude().compareTo(MAX_LAT) > 0
                    || cmd.deviceLongitude().compareTo(MIN_LON) < 0
                    || cmd.deviceLongitude().compareTo(MAX_LON) > 0) {
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        }
        if ((cmd.visitId() != null && cmd.visitId().length() > 40)
                || (cmd.stationId() != null && cmd.stationId().length() > 40)
                || (cmd.centerId() != null && cmd.centerId().length() > 40)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        switch (cmd.scanType()) {
            case "NORMAL_COLLECT", "NORMAL_DEPLOY" -> {
                if (isBlank(cmd.visitId()) || isBlank(cmd.stationId()) || cmd.centerId() != null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            case "FIRST_DOCK" -> {
                if (cmd.visitId() != null || isBlank(cmd.stationId()) || cmd.centerId() != null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            case "RECOVER" -> {
                if (isBlank(cmd.visitId()) || cmd.centerId() != null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            case "CENTER_LOAD", "CENTER_UNLOAD", "CENTER_INTAKE" -> {
                if (isBlank(cmd.visitId()) || isBlank(cmd.centerId()) || cmd.stationId() != null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            case "DIRECT_INTAKE" -> {
                if (cmd.visitId() != null || isBlank(cmd.centerId()) || cmd.stationId() != null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            case "FAULT_FOUND" -> {
                if (cmd.faultNote() == null) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
                String trimmed = cmd.faultNote().trim();
                if (trimmed.isEmpty() || trimmed.length() > 200) {
                    throw new BusinessException(FOP_INVALID_INPUT);
                }
            }
            default -> throw new BusinessException(FOP_INVALID_INPUT);
        }
    }

    /** Tx1: 멱등 키 확인, 선저장 전 검증, 적재 선점, 입고 번호 선발급, PROCESSING 스캔 삽입. */
    public Prepared prepare(ScanCommand cmd) {
        String normalizedFaultNote =
                cmd.faultNote() == null ? null : cmd.faultNote().trim();
        // 전역 잠금 순서: driver -> visit
        var driver = lockDriver(cmd.driverId());
        if (driver == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        ScanRow existing = findScan(cmd.scanId());
        if (existing != null) {
            if (!matchesExisting(existing, cmd, normalizedFaultNote)) {
                throw new BusinessException(FOP_SCAN_KEY_CONFLICT);
            }
            if (!"PROCESSING".equals(existing.status())) {
                return Prepared.alreadySettled(toScanResult(existing, driver, findVisitStatus(existing.visitId())));
            }
            return Prepared.needsCall(toPending(existing));
        }

        if (driver.activeSessionId() == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        if (("CENTER_LOAD".equals(cmd.scanType())
                        || "CENTER_UNLOAD".equals(cmd.scanType())
                        || "CENTER_INTAKE".equals(cmd.scanType())
                        || "DIRECT_INTAKE".equals(cmd.scanType()))
                && !Objects.equals(driver.centerId(), cmd.centerId())) {
            throw new BusinessException(FOP_CENTER_MISMATCH);
        }

        VisitRow visit = null;
        if (cmd.visitId() != null) {
            visit = lockVisit(cmd.visitId(), cmd.driverId());
            if (visit == null) {
                throw new BusinessException(FOP_VISIT_NOT_FOUND);
            }
            validateVisitPlace(cmd, visit);
            if (!"FAULT_FOUND".equals(cmd.scanType())) {
                if (!"PLANNED".equals(visit.status()) && !"WORKING".equals(visit.status())) {
                    throw new BusinessException(FOP_VISIT_CANCELED);
                }
                boolean otherWorking = jdbc.sql("""
                        select exists (
                            select 1
                              from visit
                             where driver_id = :driverId
                               and status = 'WORKING'
                               and visit_id <> :visitId
                        ) or exists (
                            select 1
                              from scan
                             where driver_id = :driverId
                               and status = 'PROCESSING'
                               and visit_id is not null
                               and visit_id <> :visitId
                        )
                        """)
                        .param("driverId", cmd.driverId())
                        .param("visitId", cmd.visitId())
                        .query(Boolean.class)
                        .single();
                if (otherWorking) {
                    throw new BusinessException(FOP_OTHER_VISIT_WORKING);
                }
            }
        } else if ("FIRST_DOCK".equals(cmd.scanType())) {
            boolean otherWorking = jdbc.sql("""
                    select exists (
                        select 1
                          from visit
                         where driver_id = :driverId
                           and status = 'WORKING'
                           and (station_id is null or station_id <> :stationId)
                    ) or exists (
                        select 1
                          from scan
                         where driver_id = :driverId
                           and status = 'PROCESSING'
                           and visit_id is not null
                           and (station_id is null or station_id <> :stationId)
                    )
                    """)
                    .param("driverId", cmd.driverId())
                    .param("stationId", cmd.stationId())
                    .query(Boolean.class)
                    .single();
            if (otherWorking) {
                throw new BusinessException(FOP_OTHER_VISIT_WORKING);
            }
            // 미배치 최초 거치는 트럭에 실려 있는 자전거(carried_bike)에 허용하지 않는다(F-FOP-07 A1-1).
            CarriedRow carried = findCarriedBike(cmd.bikeNo());
            if (carried != null) {
                if ("BROKEN".equals(carried.loadType())) {
                    throw new BusinessException(FOP_BROKEN_BIKE_NOT_DEPLOYABLE);
                }
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        } else if ("DIRECT_INTAKE".equals(cmd.scanType())) {
            boolean otherWorking = jdbc.sql("""
                    select exists (
                        select 1
                          from visit
                         where driver_id = :driverId
                           and status = 'WORKING'
                           and place_type <> 'CENTER'
                    ) or exists (
                        select 1
                          from scan
                         where driver_id = :driverId
                           and status = 'PROCESSING'
                           and visit_id is not null
                           and center_id is null
                    )
                    """)
                    .param("driverId", cmd.driverId())
                    .query(Boolean.class)
                    .single();
            if (otherWorking) {
                throw new BusinessException(FOP_OTHER_VISIT_WORKING);
            }
            // API-RNT-35는 운송 중과 미배치(점검)를 구분하지 않으므로 트럭 적재 자전거는 DIRECT_INTAKE를 선차단한다.
            if (findCarriedBike(cmd.bikeNo()) != null) {
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        }

        if ("NORMAL_DEPLOY".equals(cmd.scanType()) || "CENTER_UNLOAD".equals(cmd.scanType())) {
            CarriedRow carried = findCarriedBike(cmd.bikeNo());
            if (carried == null || !cmd.driverId().equals(carried.driverId())) {
                throw new BusinessException(FOP_BIKE_NOT_CARRIED);
            }
            if ("BROKEN".equals(carried.loadType())) {
                if ("NORMAL_DEPLOY".equals(cmd.scanType())) {
                    throw new BusinessException(FOP_BROKEN_BIKE_NOT_DEPLOYABLE);
                }
                throw new BusinessException(FOP_BIKE_NOT_CARRIED);
            }
        } else if ("CENTER_INTAKE".equals(cmd.scanType())) {
            CarriedRow carried = findCarriedBike(cmd.bikeNo());
            if (carried == null || !cmd.driverId().equals(carried.driverId()) || !"BROKEN".equals(carried.loadType())) {
                throw new BusinessException(FOP_BIKE_NOT_CARRIED);
            }
        }

        String taskId = resolveTaskId(cmd);
        if ("RECOVER".equals(cmd.scanType()) && taskId == null) {
            throw new BusinessException(FOP_TASK_BIKE_NOT_FOUND);
        }

        boolean bikePending =
                jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where bike_no = ? and status = 'PROCESSING'
                )
                """).param(cmd.bikeNo()).query(Boolean.class).single();
        if (bikePending) {
            throw new BusinessException(FOP_BIKE_SCAN_PENDING);
        }
        if ("RECOVER".equals(cmd.scanType())) {
            boolean notFoundPending =
                    jdbc.sql("""
                    select exists (
                        select 1
                          from not_found_report
                         where bike_no = ? and status = 'PROCESSING'
                    )
                    """).param(cmd.bikeNo()).query(Boolean.class).single();
            if (notFoundPending) {
                throw new BusinessException(FOP_BIKE_SCAN_PENDING);
            }
        }
        boolean isIntake = "CENTER_INTAKE".equals(cmd.scanType()) || "DIRECT_INTAKE".equals(cmd.scanType());
        if (isIntake) {
            boolean intakePending =
                    jdbc.sql("""
                    select exists (
                        select 1
                          from intake
                         where bike_no = ? and status = 'PROCESSING'
                    )
                    """).param(cmd.bikeNo()).query(Boolean.class).single();
            if (intakePending) {
                throw new BusinessException(FOP_BIKE_SCAN_PENDING);
            }
        }

        boolean reservesLoad = "NORMAL_COLLECT".equals(cmd.scanType())
                || "CENTER_LOAD".equals(cmd.scanType())
                || "RECOVER".equals(cmd.scanType());
        if (reservesLoad) {
            int reserved = jdbc.sql("""
                    update driver
                       set pending_load = pending_load + 1
                     where driver_id = :driverId
                       and normal_load + broken_load + pending_load < 15
                    """).param("driverId", cmd.driverId()).update();
            if (reserved != 1) {
                throw new BusinessException(FOP_LOAD_LIMIT_EXCEEDED);
            }
        }

        String intakeId = null;
        if (isIntake) {
            intakeId = numbers.next();
            String source = "CENTER_INTAKE".equals(cmd.scanType()) ? "DRIVER_UNLOAD" : "DIRECT";
            try {
                jdbc.sql("""
                        insert into intake(intake_id, bike_no, center_id, source, status, driver_id)
                        values (:intakeId, :bikeNo, :centerId, :source, 'PROCESSING', :driverId)
                        """)
                        .param("intakeId", intakeId)
                        .param("bikeNo", cmd.bikeNo())
                        .param("centerId", cmd.centerId())
                        .param("source", source)
                        .param("driverId", cmd.driverId())
                        .update();
            } catch (DataIntegrityViolationException ex) {
                if (rootMessage(ex).contains("uq_intake_processing")) {
                    throw new BusinessException(FOP_BIKE_SCAN_PENDING);
                }
                throw ex;
            }
        }

        OffsetDateTime scannedKst = cmd.scannedAt().withOffsetSameInstant(KST);
        try {
            jdbc.sql("""
                    insert into scan(
                        scan_id, driver_id, session_id, bike_no, scan_type, status,
                        visit_id, task_id, station_id, center_id, intake_id, fault_note,
                        device_latitude, device_longitude, is_manual_place, scanned_at
                    ) values (
                        :scanId, :driverId, :sessionId, :bikeNo, :scanType, 'PROCESSING',
                        :visitId, :taskId, :stationId, :centerId, :intakeId, :faultNote,
                        :lat, :lon, :manualPlace, :scannedAt
                    )
                    """)
                    .param("scanId", cmd.scanId())
                    .param("driverId", cmd.driverId())
                    .param("sessionId", driver.activeSessionId())
                    .param("bikeNo", cmd.bikeNo())
                    .param("scanType", cmd.scanType())
                    .param("visitId", cmd.visitId(), Types.VARCHAR)
                    .param("taskId", taskId, Types.VARCHAR)
                    .param("stationId", cmd.stationId(), Types.VARCHAR)
                    .param("centerId", cmd.centerId(), Types.VARCHAR)
                    .param("intakeId", intakeId, Types.VARCHAR)
                    .param("faultNote", normalizedFaultNote, Types.VARCHAR)
                    .param("lat", cmd.deviceLatitude(), Types.NUMERIC)
                    .param("lon", cmd.deviceLongitude(), Types.NUMERIC)
                    .param("manualPlace", cmd.isManualPlace())
                    .param("scannedAt", scannedKst, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        } catch (DataIntegrityViolationException ex) {
            String message = rootMessage(ex);
            if (message.contains("pk_scan")) {
                throw new BusinessException(FOP_SCAN_KEY_CONFLICT);
            }
            if (message.contains("uq_scan_bike_processing")) {
                throw new BusinessException(FOP_BIKE_SCAN_PENDING);
            }
            throw ex;
        }

        // uq_scan_bike_processing 선점 직후 적재 여부를 재검증해 타 기사 회수 확정과의 TOCTOU 경합을 차단한다.
        if ("DIRECT_INTAKE".equals(cmd.scanType())) {
            if (findCarriedBike(cmd.bikeNo()) != null) {
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        } else if ("FIRST_DOCK".equals(cmd.scanType())) {
            CarriedRow carriedAfterClaim = findCarriedBike(cmd.bikeNo());
            if (carriedAfterClaim != null) {
                if ("BROKEN".equals(carriedAfterClaim.loadType())) {
                    throw new BusinessException(FOP_BROKEN_BIKE_NOT_DEPLOYABLE);
                }
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        }

        return Prepared.needsCall(new PendingScan(
                cmd.scanId(),
                cmd.driverId(),
                cmd.scanType(),
                cmd.bikeNo(),
                cmd.visitId(),
                taskId,
                cmd.stationId(),
                cmd.centerId(),
                intakeId,
                normalizedFaultNote,
                scannedKst));
    }

    /** Tx2: API-RNT-34 응답을 조건부 갱신으로 1회만 반영한다. */
    public ScanResult settleScan(String scanId, ScanReply reply, boolean incrementCheckCount) {
        ScanRow initial = requireScan(scanId);
        // 전역 잠금 순서: driver -> visit
        var driver = requireLockedDriver(initial.driverId());
        VisitRow visit = initial.visitId() == null ? null : lockVisit(initial.visitId(), initial.driverId());
        ScanRow scan = requireScan(scanId);

        if (!"PROCESSING".equals(scan.status())) {
            return toScanResult(scan, driver, visit == null ? null : visit.status());
        }

        OffsetDateTime settledAt = dbTime.now().atOffset(KST);
        boolean confirmed = "APPLIED".equals(reply.result());
        String newStatus = confirmed ? "CONFIRMED" : "FAILED";
        String failCode = confirmed ? null : (reply.rejectCode() != null ? reply.rejectCode() : "REJECTED");
        boolean isInspection = (("NORMAL_COLLECT".equals(scan.scanType()) || "RECOVER".equals(scan.scanType()))
                        && confirmed
                        && reply.isInspection())
                || (!confirmed && "INSPECTION".equals(failCode));
        String loadType = null;
        if (confirmed) {
            if ("NORMAL_COLLECT".equals(scan.scanType())) {
                loadType = reply.isInspection() ? "BROKEN" : "NORMAL";
            } else if ("CENTER_LOAD".equals(scan.scanType())) {
                loadType = "NORMAL";
            } else if ("RECOVER".equals(scan.scanType())) {
                loadType = "BROKEN";
            }
        }
        String rentalStationStatus = null;
        if (!confirmed && "STATION_NOT_OPERATING".equals(failCode)) {
            rentalStationStatus = reply.stationStatus() != null ? reply.stationStatus() : "WAIT_INSTALL";
        }

        int updated = jdbc.sql("""
                update scan
                   set status = :status,
                       settled_at = :settledAt,
                       fail_code = :failCode,
                       rental_station_status = :rentalStationStatus,
                       load_type = :loadType,
                       is_inspection = :isInspection,
                       check_count = check_count + :checkDelta
                 where scan_id = :scanId
                   and status = 'PROCESSING'
                """)
                .param("status", newStatus)
                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("failCode", failCode, Types.VARCHAR)
                .param("rentalStationStatus", rentalStationStatus, Types.VARCHAR)
                .param("loadType", loadType, Types.VARCHAR)
                .param("isInspection", isInspection)
                .param("checkDelta", incrementCheckCount ? 1 : 0)
                .param("scanId", scanId)
                .update();

        if (updated == 1) {
            applyScanSideEffects(scan, visit, confirmed, failCode, loadType, isInspection, settledAt);
        }

        return currentResult(scanId, initial.driverId());
    }

    /** Tx2: API-RNT-35 정비센터 입고 응답을 조건부 갱신으로 1회만 반영하고 EV-FOP-02를 기록한다. */
    public ScanResult settleIntake(String scanId, IntakeReply reply, boolean incrementCheckCount) {
        ScanRow initial = requireScan(scanId);
        // 전역 잠금 순서: driver -> visit
        var driver = requireLockedDriver(initial.driverId());
        VisitRow visit = initial.visitId() == null ? null : lockVisit(initial.visitId(), initial.driverId());
        ScanRow scan = requireScan(scanId);

        if (!"PROCESSING".equals(scan.status())) {
            return toScanResult(scan, driver, visit == null ? null : visit.status());
        }

        OffsetDateTime settledAt = dbTime.now().atOffset(KST);
        boolean confirmed = "APPLIED".equals(reply.result());
        String newStatus = confirmed ? "CONFIRMED" : "FAILED";
        String failCode = confirmed ? null : (reply.rejectCode() != null ? reply.rejectCode() : "REJECTED");

        int updated = jdbc.sql("""
                update scan
                   set status = :status,
                       settled_at = :settledAt,
                       fail_code = :failCode,
                       check_count = check_count + :checkDelta
                 where scan_id = :scanId
                   and status = 'PROCESSING'
                """)
                .param("status", newStatus)
                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("failCode", failCode, Types.VARCHAR)
                .param("checkDelta", incrementCheckCount ? 1 : 0)
                .param("scanId", scanId)
                .update();

        if (updated == 1) {
            String intakeId = Objects.requireNonNull(scan.intakeId());
            String centerId = Objects.requireNonNull(scan.centerId());
            int intakeUpdated = jdbc.sql("""
                    update intake
                       set status = :status,
                           completed_at = :completedAt,
                           fail_code = :failCode
                     where intake_id = :intakeId
                       and status = 'PROCESSING'
                    """)
                    .param("status", newStatus)
                    .param("completedAt", confirmed ? settledAt : null, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("failCode", failCode, Types.VARCHAR)
                    .param("intakeId", intakeId)
                    .update();

            if (confirmed && intakeUpdated == 1) {
                centerIntakeEvents.record(
                        new CenterIntakeEvents.Completed(intakeId, scan.bikeNo(), centerId, settledAt));
                if ("CENTER_INTAKE".equals(scan.scanType())) {
                    int deleted = jdbc.sql("""
                            delete from carried_bike
                             where bike_no = :bikeNo and driver_id = :driverId
                            """)
                            .param("bikeNo", scan.bikeNo())
                            .param("driverId", scan.driverId())
                            .update();
                    if (deleted == 1) {
                        jdbc.sql("update driver set broken_load = broken_load - 1 where driver_id = ?")
                                .param(scan.driverId())
                                .update();
                    }
                    deleteWaitingClosureHandover(scan.bikeNo());

                    if (visit != null) {
                        startVisitIfPlanned(visit, settledAt);
                        incrementTaskDone(scan.taskId());
                        int remainingBrokenLoad = jdbc.sql("select broken_load from driver where driver_id = ?")
                                .param(scan.driverId())
                                .query(Integer.class)
                                .single();
                        boolean hasPending = hasRemainingPendingScan(visit.visitId());
                        if (remainingBrokenLoad == 0 && !hasPending) {
                            int closed = jdbc.sql("""
                                    update visit
                                       set status = 'DONE',
                                           started_at = coalesce(started_at, :settledAt),
                                           closed_at = :settledAt,
                                           is_relocation_counted = false
                                     where visit_id = :visitId
                                       and status in ('PLANNED', 'WORKING')
                                    """)
                                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                                    .param("visitId", visit.visitId())
                                    .update();
                            if (closed == 1) {
                                closeOpenVisitTasks(visit.visitId(), settledAt);
                            }
                        }
                        requestRecalc(visit.centerId());
                    }
                }
            }
            closeVisitIfTenantEnded(visit, settledAt);
        }

        return currentResult(scanId, initial.driverId());
    }

    /** Tx2: API-RNT-37 작업 중 고장 발견 응답을 조건부 갱신으로 1회만 반영한다. */
    public ScanResult settleFault(String scanId, FaultReply reply, boolean incrementCheckCount) {
        ScanRow initial = requireScan(scanId);
        var driver = requireLockedDriver(initial.driverId());
        VisitRow visit = initial.visitId() == null ? null : lockVisit(initial.visitId(), initial.driverId());
        ScanRow scan = requireScan(scanId);

        if (!"PROCESSING".equals(scan.status())) {
            return toScanResult(scan, driver, visit == null ? null : visit.status());
        }

        OffsetDateTime settledAt = dbTime.now().atOffset(KST);
        boolean confirmed = "INSPECTION_REQUESTED".equals(reply.result());
        String newStatus = confirmed ? "CONFIRMED" : "FAILED";
        String failCode = confirmed ? null : (reply.rejectCode() != null ? reply.rejectCode() : "REJECTED");

        String loadType = null;
        if (confirmed) {
            CarriedRow carried = findCarriedBike(scan.bikeNo());
            if (carried != null && scan.driverId().equals(carried.driverId())) {
                loadType = "BROKEN";
            }
        }

        int updated = jdbc.sql("""
                update scan
                   set status = :status,
                       settled_at = :settledAt,
                       fail_code = :failCode,
                       load_type = :loadType,
                       check_count = check_count + :checkDelta
                 where scan_id = :scanId
                   and status = 'PROCESSING'
                """)
                .param("status", newStatus)
                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("failCode", failCode, Types.VARCHAR)
                .param("loadType", loadType, Types.VARCHAR)
                .param("checkDelta", incrementCheckCount ? 1 : 0)
                .param("scanId", scanId)
                .update();

        if (updated == 1) {
            if (confirmed && loadType != null) {
                int reclassified = jdbc.sql("""
                        update carried_bike
                           set load_type = 'BROKEN',
                               reclassified_scan_id = :scanId
                         where bike_no = :bikeNo
                           and driver_id = :driverId
                           and load_type = 'NORMAL'
                        """)
                        .param("scanId", scanId)
                        .param("bikeNo", scan.bikeNo())
                        .param("driverId", scan.driverId())
                        .update();
                if (reclassified == 1) {
                    jdbc.sql("""
                            update driver
                               set normal_load = normal_load - 1,
                                   broken_load = broken_load + 1
                             where driver_id = :driverId
                            """).param("driverId", scan.driverId()).update();
                    syncClosureHandoverBroken(scan.bikeNo());
                }
            }
            closeVisitIfTenantEnded(visit, settledAt);
        }

        return currentResult(scanId, initial.driverId());
    }

    /** 무응답 시 현재 DB 상태를 읽어 응답(필요 시 30초 확인 횟수 증가). */
    public ScanResult readUnsettled(String scanId, String driverId, boolean incrementCheckCount) {
        if (incrementCheckCount) {
            jdbc.sql("""
                    update scan
                       set check_count = check_count + 1
                     where scan_id = ? and status = 'PROCESSING'
                    """).param(scanId).update();
        }
        return currentResult(scanId, driverId);
    }

    /** F-FOP-11 1단계: 생성 후 minAgeSeconds 이상 경과한 PROCESSING 스캔을 조회한다. */
    public List<PendingScan> findStalePendingScans(long minAgeSeconds, int limit) {
        OffsetDateTime cutoff = dbTime.now().minusSeconds(minAgeSeconds).atOffset(KST);
        return jdbc.sql("""
                select scan_id, driver_id, scan_type, bike_no, visit_id, task_id,
                       station_id, center_id, intake_id, fault_note, scanned_at
                  from scan
                 where status = 'PROCESSING'
                   and created_at <= :cutoff
                   and scan_type in (:types)
                 order by created_at asc, scan_id asc
                 limit :limit
                """)
                .param("cutoff", cutoff, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("types", SUPPORTED_RECONCILE_TYPES)
                .param("limit", limit)
                .query((rs, idx) -> new PendingScan(
                        rs.getString("scan_id"),
                        rs.getString("driver_id"),
                        rs.getString("scan_type"),
                        rs.getString("bike_no"),
                        rs.getString("visit_id"),
                        rs.getString("task_id"),
                        rs.getString("station_id"),
                        rs.getString("center_id"),
                        rs.getString("intake_id"),
                        rs.getString("fault_note"),
                        rs.getObject("scanned_at", OffsetDateTime.class).withOffsetSameInstant(KST)))
                .list();
    }

    private void applyScanSideEffects(
            ScanRow scan,
            @Nullable VisitRow visit,
            boolean confirmed,
            @Nullable String failCode,
            @Nullable String loadType,
            boolean isInspection,
            OffsetDateTime settledAt) {
        switch (scan.scanType()) {
            case "NORMAL_COLLECT", "CENTER_LOAD" -> {
                if (confirmed) {
                    boolean broken = "BROKEN".equals(loadType);
                    jdbc.sql("""
                            update driver
                               set pending_load = pending_load - 1,
                                   normal_load = normal_load + :normalDelta,
                                   broken_load = broken_load + :brokenDelta
                             where driver_id = :driverId
                            """)
                            .param("normalDelta", broken ? 0 : 1)
                            .param("brokenDelta", broken ? 1 : 0)
                            .param("driverId", scan.driverId())
                            .update();

                    jdbc.sql("""
                            insert into carried_bike(bike_no, driver_id, load_type, loaded_scan_id, loaded_at)
                            values (:bikeNo, :driverId, :loadType, :scanId, :loadedAt)
                            """)
                            .param("bikeNo", scan.bikeNo())
                            .param("driverId", scan.driverId())
                            .param("loadType", broken ? "BROKEN" : "NORMAL")
                            .param("scanId", scan.scanId())
                            .param("loadedAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                            .update();

                    if (visit != null) {
                        startVisitIfPlanned(visit, settledAt);
                        if ("NORMAL_COLLECT".equals(scan.scanType()) && !isInspection) {
                            jdbc.sql("update visit set collected_qty = collected_qty + 1 where visit_id = ?")
                                    .param(visit.visitId())
                                    .update();
                            incrementTaskDone(scan.taskId());
                        }
                    }

                    // D-FOP-29: 운영 종료 반영 뒤 확정된 수거·상차는 인계 목록에도 넣는다.
                    insertClosureHandoverIfEnded(scan.bikeNo(), scan.driverId(), broken ? "BROKEN" : "NORMAL");
                } else {
                    jdbc.sql("update driver set pending_load = pending_load - 1 where driver_id = ?")
                            .param(scan.driverId())
                            .update();
                }
            }
            case "RECOVER" -> {
                if (confirmed) {
                    jdbc.sql("""
                            update driver
                               set pending_load = pending_load - 1,
                                   broken_load = broken_load + 1
                             where driver_id = :driverId
                            """).param("driverId", scan.driverId()).update();

                    jdbc.sql("""
                            insert into carried_bike(bike_no, driver_id, load_type, loaded_scan_id, loaded_at)
                            values (:bikeNo, :driverId, 'BROKEN', :scanId, :loadedAt)
                            """)
                            .param("bikeNo", scan.bikeNo())
                            .param("driverId", scan.driverId())
                            .param("scanId", scan.scanId())
                            .param("loadedAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                            .update();

                    if (scan.taskId() != null) {
                        jdbc.sql("""
                                update task_bike
                                   set status = 'RECOVERED',
                                       closed_at = :settledAt
                                 where task_id = :taskId
                                   and bike_no = :bikeNo
                                   and status = 'PENDING'
                                """)
                                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                                .param("taskId", scan.taskId())
                                .param("bikeNo", scan.bikeNo())
                                .update();
                        incrementTaskDone(scan.taskId());
                    }

                    if (visit != null) {
                        if ("OUTSIDE".equals(visit.placeType())) {
                            int closed = jdbc.sql("""
                                    update visit
                                       set status = 'DONE',
                                           started_at = coalesce(started_at, :settledAt),
                                           closed_at = :settledAt,
                                           close_reason = 'MANUAL_RECOVERED',
                                           is_relocation_counted = false
                                     where visit_id = :visitId
                                       and status in ('PLANNED', 'WORKING')
                                    """)
                                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                                    .param("visitId", visit.visitId())
                                    .update();
                            if (closed == 1) {
                                closeOpenVisitTasks(visit.visitId(), settledAt);
                                requestRecalc(visit.centerId());
                            }
                        } else {
                            startVisitIfPlanned(visit, settledAt);
                        }
                    }

                    // D-FOP-29: 운영 종료 반영 뒤 확정된 고장 회수는 인계 목록에도 넣는다.
                    insertClosureHandoverIfEnded(scan.bikeNo(), scan.driverId(), "BROKEN");
                } else {
                    jdbc.sql("update driver set pending_load = pending_load - 1 where driver_id = ?")
                            .param(scan.driverId())
                            .update();
                }
            }
            case "NORMAL_DEPLOY", "CENTER_UNLOAD" -> {
                if (confirmed) {
                    int deleted = jdbc.sql("""
                            delete from carried_bike
                             where bike_no = :bikeNo and driver_id = :driverId
                            """)
                            .param("bikeNo", scan.bikeNo())
                            .param("driverId", scan.driverId())
                            .update();
                    if (deleted == 1) {
                        jdbc.sql("update driver set normal_load = normal_load - 1 where driver_id = ?")
                                .param(scan.driverId())
                                .update();
                    }
                    if (visit != null) {
                        startVisitIfPlanned(visit, settledAt);
                        if ("NORMAL_DEPLOY".equals(scan.scanType())) {
                            jdbc.sql("update visit set deployed_qty = deployed_qty + 1 where visit_id = ?")
                                    .param(visit.visitId())
                                    .update();
                            incrementTaskDone(scan.taskId());
                        }
                    }

                    // 운영 종료 반영 뒤 지연 확정된 거치·센터 하차는 WAITING 인계 행을 정리한다(ERD 3.26).
                    deleteWaitingClosureHandover(scan.bikeNo());
                } else if ("INSPECTION".equals(failCode)) {
                    // F-FOP-07 E4: 트럭에 실려 있으면 정상 적재를 고장으로 1회만 전환(총량 유지).
                    int reclassified = jdbc.sql("""
                            update carried_bike
                               set load_type = 'BROKEN',
                                   reclassified_scan_id = :scanId
                             where bike_no = :bikeNo
                               and driver_id = :driverId
                               and load_type = 'NORMAL'
                            """)
                            .param("scanId", scan.scanId())
                            .param("bikeNo", scan.bikeNo())
                            .param("driverId", scan.driverId())
                            .update();
                    if (reclassified == 1) {
                        jdbc.sql("""
                                update driver
                                   set normal_load = normal_load - 1,
                                       broken_load = broken_load + 1
                                 where driver_id = :driverId
                                """).param("driverId", scan.driverId()).update();
                        jdbc.sql("update scan set is_reclassified = true where scan_id = ?")
                                .param(scan.scanId())
                                .update();
                        syncClosureHandoverBroken(scan.bikeNo());
                    }
                } else if ("STATION_NOT_OPERATING".equals(failCode)
                        && "NORMAL_DEPLOY".equals(scan.scanType())
                        && visit != null) {
                    // F-FOP-07 E5, D-FOP-35: 미착수 PLANNED 방문만 취소하고 재계산을 요청한다.
                    // 처리 중 스캔뿐 아니라 처리 중 미발견 보고가 남아 있어도 방문 취소를 보류한다.
                    int canceled = jdbc.sql("""
                            update visit
                               set status = 'CANCELED',
                                   closed_at = :settledAt,
                                   close_reason = 'STATION_CLOSED'
                             where visit_id = :visitId
                               and status = 'PLANNED'
                               and not exists (
                                   select 1 from scan s where s.visit_id = visit.visit_id and s.status = 'PROCESSING'
                               )
                               and not exists (
                                   select 1
                                     from not_found_report nf
                                    where nf.visit_id = visit.visit_id
                                      and nf.status = 'PROCESSING'
                               )
                            """)
                            .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                            .param("visitId", visit.visitId())
                            .update();
                    if (canceled == 1) {
                        cancelVisitTasks(visit.visitId(), settledAt);
                    }
                    requestRecalc(visit.centerId());
                }
            }
            case "FIRST_DOCK" -> {
                // 미배치 최초 거치는 적재량·방문·EV-FOP-01 변동 없음(F-FOP-07 A1-1).
            }
            default -> {}
        }

        closeVisitIfTenantEnded(visit, settledAt);
    }

    private void startVisitIfPlanned(VisitRow visit, OffsetDateTime settledAt) {
        if ("PLANNED".equals(visit.status())) {
            jdbc.sql("""
                    update visit
                       set status = 'WORKING',
                           started_at = :settledAt
                     where visit_id = :visitId
                       and status = 'PLANNED'
                    """)
                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("visitId", visit.visitId())
                    .update();
        }
    }

    private void incrementTaskDone(@Nullable String taskId) {
        if (taskId == null) {
            return;
        }
        jdbc.sql("""
                update visit_task
                   set done_qty = done_qty + 1
                 where task_id = ? and status = 'OPEN'
                """).param(taskId).update();
    }

    private void closeOpenVisitTasks(String visitId, OffsetDateTime closedAt) {
        jdbc.sql("""
                with closed_tasks as (
                    update visit_task
                       set status = 'DONE',
                           closed_at = :closedAt
                     where visit_id = :visitId and status = 'OPEN'
                    returning task_id
                )
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :closedAt
                  from closed_tasks
                 where task_bike.task_id = closed_tasks.task_id
                   and task_bike.status = 'PENDING'
                """)
                .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("visitId", visitId)
                .update();
    }

    private void cancelVisitTasks(String visitId, OffsetDateTime closedAt) {
        jdbc.sql("""
                with tasks as (
                    update visit_task
                       set status = 'CANCELED',
                           closed_at = :closedAt
                     where visit_id = :visitId and status = 'OPEN'
                    returning task_id
                )
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :closedAt
                  from tasks
                 where task_bike.task_id = tasks.task_id
                   and task_bike.status = 'PENDING'
                """)
                .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("visitId", visitId)
                .update();
    }

    private boolean hasRemainingPendingScan(String visitId) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where visit_id = :visitId and status = 'PROCESSING'
                ) or exists (
                    select 1
                      from not_found_report
                     where visit_id = :visitId and status = 'PROCESSING'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
    }

    private void closeVisitIfTenantEnded(@Nullable VisitRow lockedVisit, OffsetDateTime settledAt) {
        if (lockedVisit == null || findClosureAppliedNo() == null) {
            return;
        }
        if (hasRemainingPendingScan(lockedVisit.visitId())) {
            return;
        }
        VisitRow fresh = jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, collected_qty, deployed_qty
                  from visit
                 where visit_id = ?
                """)
                .param(lockedVisit.visitId())
                .query(VisitRow.class)
                .optional()
                .orElse(null);
        if (fresh == null) {
            return;
        }
        if ("WORKING".equals(fresh.status())) {
            boolean counted = "STATION".equals(fresh.placeType()) && (fresh.collectedQty() + fresh.deployedQty() >= 1);
            int closed = jdbc.sql("""
                    update visit
                       set status = 'DONE',
                           closed_at = :closedAt,
                           close_reason = 'TENANT_ENDED',
                           is_relocation_counted = :counted
                     where visit_id = :visitId
                       and status = 'WORKING'
                    """)
                    .param("closedAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("counted", counted)
                    .param("visitId", fresh.visitId())
                    .update();
            if (closed == 1) {
                closeOpenVisitTasks(fresh.visitId(), settledAt);
                if (counted && fresh.stationId() != null) {
                    relocationEvents.record(new Completed(
                            fresh.visitId(), fresh.stationId(), settledAt, fresh.deployedQty(), fresh.collectedQty()));
                }
            }
        } else if ("PLANNED".equals(fresh.status())) {
            int canceled = jdbc.sql("""
                    update visit
                       set status = 'CANCELED',
                           closed_at = :closedAt,
                           close_reason = 'TENANT_ENDED'
                     where visit_id = :visitId
                       and status = 'PLANNED'
                    """)
                    .param("closedAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("visitId", fresh.visitId())
                    .update();
            if (canceled == 1) {
                cancelVisitTasks(fresh.visitId(), settledAt);
            }
        }
    }

    private void requestRecalc(String centerId) {
        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                values (:centerId, 1)
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).param("centerId", centerId).update();
    }

    private void insertClosureHandoverIfEnded(String bikeNo, String driverId, String loadType) {
        Long closureAppliedNo = findClosureAppliedNo();
        if (closureAppliedNo == null) {
            return;
        }
        jdbc.sql("""
                insert into closure_handover(closure_applied_no, bike_no, driver_id, load_type, status)
                values (:closureNo, :bikeNo, :driverId, :loadType, 'WAITING')
                on conflict (closure_applied_no, bike_no) do nothing
                """)
                .param("closureNo", closureAppliedNo)
                .param("bikeNo", bikeNo)
                .param("driverId", driverId)
                .param("loadType", loadType)
                .update();
    }

    private void deleteWaitingClosureHandover(String bikeNo) {
        Long closureAppliedNo = findClosureAppliedNo();
        if (closureAppliedNo == null) {
            return;
        }
        jdbc.sql("""
                delete from closure_handover
                 where closure_applied_no = :closureNo
                   and bike_no = :bikeNo
                   and status = 'WAITING'
                """)
                .param("closureNo", closureAppliedNo)
                .param("bikeNo", bikeNo)
                .update();
    }

    private void syncClosureHandoverBroken(String bikeNo) {
        Long closureAppliedNo = findClosureAppliedNo();
        if (closureAppliedNo == null) {
            return;
        }
        jdbc.sql("""
                update closure_handover
                   set load_type = 'BROKEN'
                 where closure_applied_no = :closureNo
                   and bike_no = :bikeNo
                   and status = 'WAITING'
                   and load_type = 'NORMAL'
                """)
                .param("closureNo", closureAppliedNo)
                .param("bikeNo", bikeNo)
                .update();
    }

    private @Nullable Long findClosureAppliedNo() {
        return jdbc.sql("""
                select closure_applied_no
                  from tenant_snapshot
                 where singleton_id = 1
                   for share
                """)
                .query((rs, idx) -> new ClosureRow(rs.getObject("closure_applied_no", Long.class)))
                .optional()
                .map(ClosureRow::closureAppliedNo)
                .orElse(null);
    }

    private @Nullable CarriedRow findCarriedBike(String bikeNo) {
        return jdbc.sql("""
                select driver_id, load_type
                  from carried_bike
                 where bike_no = ?
                """).param(bikeNo).query(CarriedRow.class).optional().orElse(null);
    }

    private static String rootMessage(Throwable ex) {
        Throwable cursor = ex;
        while (cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        String msg = cursor.getMessage();
        return msg == null ? "" : msg;
    }

    private void validateVisitPlace(ScanCommand cmd, VisitRow visit) {
        if ((cmd.visitId() != null && cmd.visitId().length() > 40)
                || (cmd.stationId() != null && cmd.stationId().length() > 40)
                || (cmd.centerId() != null && cmd.centerId().length() > 40)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        switch (cmd.scanType()) {
            case "NORMAL_COLLECT", "NORMAL_DEPLOY" -> {
                if (!"STATION".equals(visit.placeType()) || !Objects.equals(visit.stationId(), cmd.stationId())) {
                    throw new BusinessException(FOP_VISIT_NOT_FOUND);
                }
            }
            case "RECOVER" -> {
                if ("STATION".equals(visit.placeType())) {
                    if (!Objects.equals(visit.stationId(), cmd.stationId())) {
                        throw new BusinessException(FOP_VISIT_NOT_FOUND);
                    }
                } else if ("OUTSIDE".equals(visit.placeType())) {
                    if (cmd.stationId() != null) {
                        throw new BusinessException(FOP_VISIT_NOT_FOUND);
                    }
                } else {
                    throw new BusinessException(FOP_VISIT_NOT_FOUND);
                }
            }
            case "CENTER_LOAD", "CENTER_UNLOAD", "CENTER_INTAKE" -> {
                if (!"CENTER".equals(visit.placeType()) || !Objects.equals(visit.centerId(), cmd.centerId())) {
                    throw new BusinessException(FOP_VISIT_NOT_FOUND);
                }
            }
            case "FAULT_FOUND" -> {
                if (cmd.stationId() != null && !cmd.stationId().equals(visit.stationId())) {
                    throw new BusinessException(FOP_VISIT_NOT_FOUND);
                }
                if (cmd.centerId() != null && !cmd.centerId().equals(visit.centerId())) {
                    throw new BusinessException(FOP_VISIT_NOT_FOUND);
                }
            }
            default -> {}
        }
    }

    private @Nullable String resolveTaskId(ScanCommand cmd) {
        if (cmd.visitId() == null) {
            return null;
        }
        return switch (cmd.scanType()) {
            case "NORMAL_COLLECT", "NORMAL_DEPLOY", "CENTER_UNLOAD" ->
                jdbc.sql("""
                    select task_id
                      from visit_task
                     where visit_id = :visitId
                       and work_type = :workType
                       and status = 'OPEN'
                     order by priority asc, task_id asc
                     limit 1
                    """)
                        .param("visitId", cmd.visitId())
                        .param("workType", cmd.scanType())
                        .query(String.class)
                        .optional()
                        .orElse(null);
            case "CENTER_INTAKE" ->
                jdbc.sql("""
                    select task_id
                      from visit_task
                     where visit_id = :visitId
                       and work_type = 'CENTER_UNLOAD'
                       and status = 'OPEN'
                     order by priority asc, task_id asc
                     limit 1
                    """)
                        .param("visitId", cmd.visitId())
                        .query(String.class)
                        .optional()
                        .orElse(null);
            case "RECOVER" ->
                jdbc.sql("""
                    select vt.task_id
                      from visit_task vt
                      join task_bike tb on tb.task_id = vt.task_id
                     where vt.visit_id = :visitId
                       and vt.work_type = 'BROKEN_RECOVER'
                       and vt.status = 'OPEN'
                       and tb.bike_no = :bikeNo
                       and tb.status = 'PENDING'
                     order by vt.priority asc, vt.task_id asc
                     limit 1
                    """)
                        .param("visitId", cmd.visitId())
                        .param("bikeNo", cmd.bikeNo())
                        .query(String.class)
                        .optional()
                        .orElse(null);
            case "FAULT_FOUND" ->
                jdbc.sql("""
                    select task_id
                      from visit_task
                     where visit_id = :visitId
                       and status = 'OPEN'
                     order by priority asc, task_id asc
                     limit 1
                    """)
                        .param("visitId", cmd.visitId())
                        .query(String.class)
                        .optional()
                        .orElse(null);
            default -> null;
        };
    }

    private boolean matchesExisting(ScanRow existing, ScanCommand cmd, @Nullable String normalizedFaultNote) {
        return existing.driverId().equals(cmd.driverId())
                && existing.scanType().equals(cmd.scanType())
                && existing.bikeNo().equals(cmd.bikeNo())
                && Objects.equals(existing.visitId(), cmd.visitId())
                && Objects.equals(existing.stationId(), cmd.stationId())
                && Objects.equals(existing.centerId(), cmd.centerId())
                && Objects.equals(existing.faultNote(), normalizedFaultNote);
    }

    private ScanResult currentResult(String scanId, String driverId) {
        ScanRow scan = requireScan(scanId);
        DriverRow driver = jdbc.sql("""
                select driver_id, center_id, active_session_id, normal_load, broken_load, pending_load
                  from driver
                 where driver_id = ?
                """).param(driverId).query(DriverRow.class).single();
        return toScanResult(scan, driver, findVisitStatus(scan.visitId()));
    }

    private @Nullable DriverRow lockDriver(String driverId) {
        return jdbc.sql("""
                select driver_id, center_id, active_session_id, normal_load, broken_load, pending_load
                  from driver
                 where driver_id = ?
                   for update
                """).param(driverId).query(DriverRow.class).optional().orElse(null);
    }

    private DriverRow requireLockedDriver(String driverId) {
        DriverRow driver = lockDriver(driverId);
        if (driver == null) {
            throw new IllegalStateException("스캔 대상 기사를 찾을 수 없습니다: " + driverId);
        }
        return driver;
    }

    private @Nullable VisitRow lockVisit(String visitId, String driverId) {
        return jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, collected_qty, deployed_qty
                  from visit
                 where visit_id = :visitId and driver_id = :driverId
                   for update
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .query(VisitRow.class)
                .optional()
                .orElse(null);
    }

    private @Nullable ScanRow findScan(String scanId) {
        return jdbc.sql("""
                select scan_id, driver_id, scan_type, bike_no, status,
                       visit_id, task_id, station_id, center_id, intake_id,
                       load_type, is_inspection, is_reclassified,
                       fail_code, rental_station_status, fault_note,
                       scanned_at, settled_at
                  from scan
                 where scan_id = ?
                """)
                .param(scanId)
                .query((rs, idx) -> {
                    OffsetDateTime settled = rs.getObject("settled_at", OffsetDateTime.class);
                    return new ScanRow(
                            rs.getString("scan_id"),
                            rs.getString("driver_id"),
                            rs.getString("scan_type"),
                            rs.getString("bike_no"),
                            rs.getString("status"),
                            rs.getString("visit_id"),
                            rs.getString("task_id"),
                            rs.getString("station_id"),
                            rs.getString("center_id"),
                            rs.getString("intake_id"),
                            rs.getString("load_type"),
                            rs.getBoolean("is_inspection"),
                            rs.getBoolean("is_reclassified"),
                            rs.getString("fail_code"),
                            rs.getString("rental_station_status"),
                            rs.getString("fault_note"),
                            rs.getObject("scanned_at", OffsetDateTime.class).withOffsetSameInstant(KST),
                            settled == null ? null : settled.withOffsetSameInstant(KST));
                })
                .optional()
                .orElse(null);
    }

    private ScanRow requireScan(String scanId) {
        ScanRow scan = findScan(scanId);
        if (scan == null) {
            throw new IllegalStateException("스캔 기록을 찾을 수 없습니다: " + scanId);
        }
        return scan;
    }

    private @Nullable String findVisitStatus(@Nullable String visitId) {
        if (visitId == null) {
            return null;
        }
        return jdbc.sql("select status from visit where visit_id = ?")
                .param(visitId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    private static PendingScan toPending(ScanRow row) {
        return new PendingScan(
                row.scanId(),
                row.driverId(),
                row.scanType(),
                row.bikeNo(),
                row.visitId(),
                row.taskId(),
                row.stationId(),
                row.centerId(),
                row.intakeId(),
                row.faultNote(),
                row.scannedAt());
    }

    private static ScanResult toScanResult(ScanRow scan, DriverRow driver, @Nullable String visitStatus) {
        int extraCapacity = Math.max(0, 15 - driver.normalLoad() - driver.brokenLoad() - driver.pendingLoad());
        return new ScanResult(
                scan.scanId(),
                scan.scanType(),
                scan.bikeNo(),
                scan.status(),
                scan.failCode(),
                scan.rentalStationStatus(),
                scan.loadType(),
                scan.isInspection(),
                scan.isReclassified(),
                scan.visitId(),
                visitStatus,
                scan.intakeId(),
                driver.normalLoad(),
                driver.brokenLoad(),
                extraCapacity,
                scan.settledAt());
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
