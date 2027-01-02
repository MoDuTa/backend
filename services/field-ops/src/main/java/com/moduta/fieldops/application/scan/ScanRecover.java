package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.ScanCall;
import com.moduta.fieldops.application.port.RentalScanPort.ScanReply;
import com.moduta.fieldops.application.scan.ScanLedger.PendingScan;
import com.moduta.fieldops.application.scan.ScanLedger.Prepared;
import com.moduta.fieldops.application.scan.dto.ScanCommand;
import com.moduta.fieldops.application.scan.dto.ScanResult;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-08 고장·신고 회수 QR 스캔(API-FOP-30). */
@Service
@RequiredArgsConstructor
public class ScanRecover {
    private static final Set<String> ALLOWED_TYPES = Set.of("RECOVER");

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

        String tenantId = names.tenantId().orElseThrow().value();
        ScanReply reply = rental.applyScan(
                new ScanCall(
                        pending.bikeNo(),
                        pending.scanId(),
                        "RECOVER",
                        pending.taskId(),
                        tenantId,
                        pending.stationId(),
                        null,
                        pending.scannedAt()),
                true);

        if (reply == null) {
            return Objects.requireNonNull(
                    transaction.execute(tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), false)));
        }
        return Objects.requireNonNull(transaction.execute(tx -> ledger.settleScan(pending.scanId(), reply, false)));
    }
}
