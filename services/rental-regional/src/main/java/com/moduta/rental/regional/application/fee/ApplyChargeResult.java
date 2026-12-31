package com.moduta.rental.regional.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.fee.dto.ApplyChargeResultCommand;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.UnsettledFeeRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-22 요금 처리 결과 반영. 결과를 받은 차수의 다시 보내기를 멈춘다. 새 대여 막기는 중앙 rental이 푼다. */
@Service
@RequiredArgsConstructor
public class ApplyChargeResult {

    private final RentalRepository rentals;
    private final UnsettledFeeRepository fees;
    private final AnomalyRepository anomalies;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(ApplyChargeResultCommand command) {
        Optional<Rental> rental = rentals.findForUpdate(command.rentalId());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (rental.isEmpty() || !fees.isConfirmed(command.rentalId(), command.revision())) {
            anomalies.insertIfAbsent(Anomaly.perRevision(
                    AnomalyType.UNKNOWN_RENTAL,
                    rental.map(Rental::bikeNo).orElse(null),
                    command.rentalId(),
                    command.revision(),
                    evidence(command),
                    now));
            return;
        }
        fees.settle(command.rentalId(), command.revision(), command.result(), command.rejectReason(), now);
        switch (command.result()) {
            case APPLIED -> fees.supersedeBelow(command.rentalId(), command.revision(), now);
            // 더 큰 차수가 먼저 반영돼 위에서 바꾸지 않았어도 거절은 남긴다
            case REJECTED ->
                anomalies.insertIfAbsent(Anomaly.feeRejected(
                        command.rentalId(), rental.get().bikeNo(), command.revision(), evidence(command), now));
        }
        if (!fees.hasUnsettled(command.rentalId())) {
            anomalies.closeFeeDelay(command.rentalId(), now);
        }
    }

    private static Map<String, Object> evidence(ApplyChargeResultCommand command) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("feeRevision", command.revision());
        evidence.put("result", command.result().name());
        evidence.put("rejectReason", command.rejectReason());
        evidence.put("processedAt", command.processedAt());
        return evidence;
    }
}
