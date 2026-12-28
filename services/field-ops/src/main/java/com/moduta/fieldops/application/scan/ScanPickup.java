package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.ScanCall;
import com.moduta.fieldops.application.port.RentalScanPort.ScanReply;
import com.moduta.fieldops.application.scan.dto.ScanCommand;
import com.moduta.fieldops.application.scan.dto.ScanResult;
import com.moduta.fieldops.domain.scan.ScanLedger;
import com.moduta.fieldops.domain.scan.ScanLedger.PendingScan;
import com.moduta.fieldops.domain.scan.ScanLedger.Prepared;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-07 정상 회수와 소속 센터 정상 상차 QR 스캔(API-FOP-26). */
@Service
@RequiredArgsConstructor
public class ScanPickup {
    private static final Set<String> ALLOWED_TYPES = Set.of("NORMAL_COLLECT", "CENTER_LOAD");

    private final ScanLedger ledger;
    private final RentalScanPort rental;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    public ScanResult execute(ScanCommand cmd) {
        ledger.validateInput(cmd, ALLOWED_TYPES);

        Prepared prepared = Objects.requireNonNull(transaction.execute(tx -> ledger.prepare(cmd)));
        if (prepared.settled() != null) {
            return prepared.settled();
        }
        PendingScan pending = Objects.requireNonNull(prepared.pending());

        String rentalScanType = "NORMAL_COLLECT".equals(pending.scanType()) ? "COLLECT" : "CENTER_LOAD";
        String tenantId = names.tenantId().orElseThrow().value();
        ScanReply reply = rental.applyScan(
                new ScanCall(
                        pending.bikeNo(),
                        pending.scanId(),
                        rentalScanType,
                        pending.taskId(),
                        tenantId,
                        pending.stationId(),
                        pending.centerId(),
                        pending.scannedAt()),
                true);

        if (reply == null) {
            return Objects.requireNonNull(
                    transaction.execute(tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), false)));
        }
        return Objects.requireNonNull(transaction.execute(tx -> ledger.settleScan(pending.scanId(), reply, false)));
    }
}
