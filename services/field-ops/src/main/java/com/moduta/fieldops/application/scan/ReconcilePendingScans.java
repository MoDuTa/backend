package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.FaultCall;
import com.moduta.fieldops.application.port.RentalScanPort.FaultReply;
import com.moduta.fieldops.application.port.RentalScanPort.IntakeCall;
import com.moduta.fieldops.application.port.RentalScanPort.IntakeReply;
import com.moduta.fieldops.application.port.RentalScanPort.ScanCall;
import com.moduta.fieldops.application.port.RentalScanPort.ScanReply;
import com.moduta.fieldops.application.scan.ScanLedger.PendingScan;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-11 미확정(PROCESSING) QR 스캔 자동 재확인 및 조건부 정리. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconcilePendingScans {
    private static final long MIN_AGE_SECONDS = 15L;
    private static final int BATCH_LIMIT = 100;

    private final ScanLedger ledger;
    private final RentalScanPort rental;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    public int execute() {
        List<PendingScan> targets = Objects.requireNonNull(
                transaction.execute(tx -> ledger.findStalePendingScans(MIN_AGE_SECONDS, BATCH_LIMIT)));
        if (targets.isEmpty()) {
            return 0;
        }
        String tenantId = names.tenantId().orElseThrow().value();
        int settledCount = 0;
        for (PendingScan pending : targets) {
            try {
                if ("FAULT_FOUND".equals(pending.scanType())) {
                    FaultReply reply = rental.reportFault(
                            new FaultCall(
                                    pending.bikeNo(),
                                    pending.scanId(),
                                    pending.taskId(),
                                    tenantId,
                                    Objects.requireNonNull(pending.faultNote()),
                                    pending.scannedAt()),
                            false);
                    if (reply == null) {
                        transaction.executeWithoutResult(
                                tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), true));
                    } else {
                        var result = Objects.requireNonNull(
                                transaction.execute(tx -> ledger.settleFault(pending.scanId(), reply, true)));
                        if (!"PROCESSING".equals(result.status())) {
                            settledCount++;
                        }
                    }
                } else if ("CENTER_INTAKE".equals(pending.scanType()) || "DIRECT_INTAKE".equals(pending.scanType())) {
                    IntakeReply reply = rental.applyCenterIntake(
                            new IntakeCall(
                                    pending.bikeNo(),
                                    Objects.requireNonNull(pending.intakeId()),
                                    tenantId,
                                    Objects.requireNonNull(pending.centerId()),
                                    pending.scannedAt()),
                            false);
                    if (reply == null) {
                        transaction.executeWithoutResult(
                                tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), true));
                    } else {
                        var result = Objects.requireNonNull(
                                transaction.execute(tx -> ledger.settleIntake(pending.scanId(), reply, true)));
                        if (!"PROCESSING".equals(result.status())) {
                            settledCount++;
                        }
                    }
                } else {
                    ScanReply reply = rental.applyScan(
                            new ScanCall(
                                    pending.bikeNo(),
                                    pending.scanId(),
                                    toRentalScanType(pending.scanType()),
                                    pending.taskId(),
                                    tenantId,
                                    pending.stationId(),
                                    pending.centerId(),
                                    pending.scannedAt()),
                            false);
                    if (reply == null) {
                        transaction.executeWithoutResult(
                                tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), true));
                    } else {
                        var result = Objects.requireNonNull(
                                transaction.execute(tx -> ledger.settleScan(pending.scanId(), reply, true)));
                        if (!"PROCESSING".equals(result.status())) {
                            settledCount++;
                        }
                    }
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "미확정 스캔 자동 확인 실패 scanId={} type={}",
                        pending.scanId(),
                        ex.getClass().getSimpleName());
            }
        }
        return settledCount;
    }

    private static String toRentalScanType(String scanType) {
        return switch (scanType) {
            case "NORMAL_COLLECT" -> "COLLECT";
            case "NORMAL_DEPLOY", "FIRST_DOCK" -> "DOCK";
            case "RECOVER", "CENTER_LOAD", "CENTER_UNLOAD" -> scanType;
            default -> throw new IllegalArgumentException("지원하지 않는 스캔 구분: " + scanType);
        };
    }
}
