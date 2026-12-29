package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.IntakeCall;
import com.moduta.fieldops.application.port.RentalScanPort.IntakeReply;
import com.moduta.fieldops.application.scan.ScanLedger.PendingScan;
import com.moduta.fieldops.application.scan.ScanLedger.Prepared;
import com.moduta.fieldops.application.scan.dto.ScanCommand;
import com.moduta.fieldops.application.scan.dto.ScanResult;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-08 소속 센터 하차(고장 입고)와 센터 직접 입고 QR 스캔(API-FOP-31). */
@Service
@RequiredArgsConstructor
public class ScanCenterIntake {
    private static final Set<String> ALLOWED_TYPES = Set.of("CENTER_INTAKE", "DIRECT_INTAKE");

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
        IntakeReply reply = rental.applyCenterIntake(
                new IntakeCall(
                        pending.bikeNo(),
                        Objects.requireNonNull(pending.intakeId()),
                        tenantId,
                        Objects.requireNonNull(pending.centerId()),
                        pending.scannedAt()),
                true);

        if (reply == null) {
            return Objects.requireNonNull(
                    transaction.execute(tx -> ledger.readUnsettled(pending.scanId(), pending.driverId(), false)));
        }
        return Objects.requireNonNull(transaction.execute(tx -> ledger.settleIntake(pending.scanId(), reply, false)));
    }
}
