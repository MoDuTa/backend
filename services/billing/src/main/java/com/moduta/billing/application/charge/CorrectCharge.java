package com.moduta.billing.application.charge;

import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.charge.ChargeRejectReason;
import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.ChargeRevisionContent;
import com.moduta.billing.domain.charge.ChargeRevisionRepository;
import com.moduta.billing.domain.charge.PreviousRevision;
import com.moduta.billing.domain.charge.RentalCharge;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-12 도난 요금 정정과 차액 환불 요청. 처음 받은 정정을 바로 반영하거나 최종 거절하고, 그 미납을 결제하는 중이면 보관한다(E1).
 *
 * <p>거절할 정정은 결제 중이어도 보관하지 않는다. 보관하면 앞서 보관한 반영할 정정을 밀어낸다.
 */
@Service
@RequiredArgsConstructor
public class CorrectCharge {

    private final ChargeRevisionRepository revisions;
    private final ArrearsRepository arrears;
    private final ChargeCorrector corrector;
    private final DatabaseTime databaseTime;

    /**
     * 회원 행을 잡은 F-BIL-17이 부른다.
     *
     * @param content 저장한 적이 없고 반영한 것보다 큰 차수
     */
    @Transactional
    public void execute(RentalCharge charge, ChargeRevisionContent content) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        PreviousRevision previous = findPrevious(charge, content);
        Optional<ChargeRejectReason> rejectReason = previous.findRejectReason(content);
        if (rejectReason.isPresent()) {
            corrector.reject(charge, previous, content, rejectReason.get(), now);
        } else if (arrears.findByRentalId(content.rentalId())
                .filter(Arrears::isPaymentInProgress)
                .isPresent()) {
            hold(content, now);
        } else {
            corrector.correct(charge, content, now);
        }
    }

    /** 보관한 정정은 결제가 끝나면 반영된다. 반영한 차수와 비교하면 결제하는 중에만 늘어난 정정을 받게 된다. */
    private PreviousRevision findPrevious(RentalCharge charge, ChargeRevisionContent content) {
        return revisions
                .findHeld(content.rentalId())
                .filter(held -> held.getRevision() < content.revision())
                .map(PreviousRevision::of)
                .orElseGet(() -> PreviousRevision.of(charge));
    }

    /** E1. 대여마다 가장 큰 차수만 보관한다. 결제가 끝난 트랜잭션에서 반영하고 그때 답한다. */
    private void hold(ChargeRevisionContent content, OffsetDateTime now) {
        boolean isLaterHeld = revisions
                .findHeld(content.rentalId())
                .filter(held -> held.getRevision() > content.revision())
                .isPresent();
        if (isLaterHeld) {
            revisions.insert(ChargeRevision.superseded(content), now);
            return;
        }
        revisions.supersedeIfHeld(content.rentalId(), content.revision());
        revisions.insert(ChargeRevision.held(content), now);
    }
}
