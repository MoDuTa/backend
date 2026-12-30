package com.moduta.rental.regional.application.anomaly;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyState;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.rental.EndedRental;
import com.moduta.rental.regional.domain.rental.FeeConfirmation;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.FirstFee;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-15 관리자 예외 목록(요금 항목 없음 처리). MASTER가 지정한 정책 버전으로 미뤄 둔 첫 요금을 확정한다(D-RNT-141).
 *
 * <p>대여를 먼저 잠그고 잠근 뒤에 읽은 종료 시각으로 계산한다. 이미 확정했으면 지정한 버전과 관계없이 처음 결과를 돌려준다(D-RNT-221).
 */
@Service
@RequiredArgsConstructor
public class ConfirmPendingFee {

    /** billing의 처리 결과가 오지 않으면 이만큼 뒤에 다시 보낸다(F-RNT-22 E3). */
    private static final Duration RESEND_AFTER = Duration.ofMinutes(10);

    private final ExceptionAccess access;
    private final AnomalyRepository anomalies;
    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final PolicyCopyRepository policies;
    private final FeeEventPort feeEvents;
    private final DatabaseTime databaseTime;

    @Transactional
    public FirstFee execute(ConfirmPendingFeeCommand command) {
        access.check(command.isCentralMaster(), now());
        AnomalyState anomaly = anomalies
                .find(command.getAnomalyId())
                .filter(found -> found.type() == AnomalyType.NO_FEE_ITEMS)
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_ANOMALY_NOT_FOUND));
        String rentalId = Objects.requireNonNull(anomaly.relatedId());
        EndedRental rental = rentals.findEndedForUpdate(rentalId).orElseThrow();
        if (!rental.isFeePending()) {
            return fees.findFirst(rentalId).orElseThrow();
        }
        // 잠금을 기다린 뒤의 시각이어야 확정 시각과 시행 여부가 맞는다
        OffsetDateTime now = now();
        FeeItems items = policies.find(command.getPolicyVersion())
                .filter(policy -> !policy.effectiveAt().isAfter(now))
                .flatMap(FeeItems::of)
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_POLICY_VERSION_INVALID));
        return confirm(command, rental, items, now);
    }

    private FirstFee confirm(ConfirmPendingFeeCommand command, EndedRental rental, FeeItems items, OffsetDateTime now) {
        int amount = rental.isNoCharge() ? 0 : items.calculate(rental.dueAt(), rental.endedAt());
        FeeConfirmation fee = new FeeConfirmation(
                rental.rentalId(),
                rental.userId(),
                rental.passId(),
                FirstFee.REVISION,
                amount,
                rental.endReason(),
                rental.startedAt(),
                rental.endedAt(),
                rental.returnStationId(),
                rental.isNoCharge(),
                null,
                items.policyVersion(),
                now);
        rentals.fixPendingFee(rental.rentalId(), items, items.isLateReturn(rental.dueAt(), rental.endedAt()));
        fees.insert(fee, now.plus(RESEND_AFTER));
        anomalies.closeIfOpen(command.getAnomalyId(), command.getAdminId(), null, now);
        feeEvents.publishConfirmed(fee);
        return new FirstFee(rental.rentalId(), items.policyVersion(), amount, now);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
