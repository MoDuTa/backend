package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.FaultCall;
import com.moduta.fieldops.application.port.RentalScanPort.FaultReply;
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

/** F-FOP-07 작업 중 고장 발견 QR 스캔(API-FOP-28). */
@Service
@RequiredArgsConstructor
public class ReportFaultFound {
    private static final Set<String> ALLOWED_TYPES = Set.of("FAULT_FOUND");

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
        FaultReply reply = rental.reportFault(
                new FaultCall(
                        pending.bikeNo(),
                        pending.scanId(),
                        pending.taskId(),
                        tenantId,
                        Objects.requireNonNull(pending.faultNote()),
                        pending.scannedAt()),
                true);

        if (reply == null) {
            return Objects.requireNonNull(
                    transaction.execute(tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), false)));
        }
        return Objects.requireNonNull(transaction.execute(tx -> ledger.settleFault(pending.scanId(), reply, false)));
    }
}
