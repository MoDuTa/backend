package com.moduta.billing.application.charge;

import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.ChargeRevisionRepository;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-18 결제 종료와 청구 반영(4단계). 끝난 미납 결제 때문에 보관한 요금 정정을 이어서 반영한다.
 *
 * <p>결제 결과를 반영한 트랜잭션에서 회원 행을 잡은 채 부른다. 따로 반영하면 그 사이에 멈췄을 때 다시 반영할 계기가 없다.
 */
@Service
@RequiredArgsConstructor
public class ApplyHeldCorrections {

    private final ChargeRevisionRepository revisions;
    private final RentalChargeRepository charges;
    private final ChargeCorrector corrector;
    private final DatabaseTime databaseTime;

    /**
     * 요청에 담긴 미납의 보관한 정정을 모두 반영한다.
     *
     * @param requestId 성공했거나 성공하지 못하고 끝난 미납 결제 요청
     */
    @Transactional
    public void execute(String requestId) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        for (ChargeRevision held : revisions.findHeldInPayment(requestId)) {
            corrector.correct(charges.findById(held.getRentalId()).orElseThrow(), held.toContent(), now);
        }
    }
}
