package com.moduta.fieldops.application.scan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.application.port.RentalScanPort.RecoveryFailureCall;
import com.moduta.fieldops.application.port.RentalScanPort.RecoveryFailureReply;
import com.moduta.fieldops.application.scan.NotFoundLedger.PendingNotFound;
import com.moduta.fieldops.application.scan.NotFoundLedger.Prepared;
import com.moduta.fieldops.application.scan.dto.NotFoundCommand;
import com.moduta.fieldops.application.scan.dto.NotFoundResult;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-08 자전거별 현장 미발견 보고(API-FOP-32). */
@Service
@RequiredArgsConstructor
public class ReportNotFound {
    private final NotFoundLedger ledger;
    private final RentalScanPort rental;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    public NotFoundResult execute(NotFoundCommand cmd) {
        ledger.validateInput(cmd);

        Prepared prepared = Objects.requireNonNull(transaction.execute(tx -> ledger.prepare(cmd)));
        if (prepared.settled() != null) {
            return prepared.settled();
        }
        PendingNotFound pending = Objects.requireNonNull(prepared.pending());

        String tenantId = names.tenantId().orElseThrow().value();
        RecoveryFailureReply reply = rental.reportRecoveryFailure(
                new RecoveryFailureCall(
                        pending.bikeNo(), pending.notFoundId(), pending.taskId(), tenantId, pending.reportedAt()),
                true);

        if (reply == null) {
            return Objects.requireNonNull(transaction.execute(tx -> ledger.readUnsettled(pending.notFoundId())));
        }
        return Objects.requireNonNull(transaction.execute(tx -> ledger.settle(pending.notFoundId(), reply)));
    }
}
