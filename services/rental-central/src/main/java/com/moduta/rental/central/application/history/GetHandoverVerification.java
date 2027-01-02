package com.moduta.rental.central.application.history;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import com.moduta.rental.central.domain.history.RemainingRides;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import com.moduta.rental.central.domain.history.RideVisibility;
import java.time.ZoneId;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 4단계, 인수 검증 결과 조회). 저장한 검증 기록과 지금 남은 이용 내역을 답하고 검증을 다시 하지 않는다. */
@Service
@RequiredArgsConstructor
public class GetHandoverVerification {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final HandoverVerificationRepository verifications;
    private final RideHistoryQueryRepository rides;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetHandoverVerificationResult execute(TenantId prevTenantId) {
        String tenantId = prevTenantId.value();
        Optional<HandoverVerification> verification = verifications.findCurrent(tenantId);
        // 기록이 없으면 이용 내역이 있어도 두 값을 답하지 않는다. tenant가 이 응답으로 0건이나 미배포를 판정하지 않게 한다(D-RNT-212)
        return new GetHandoverVerificationResult(
                tenantId, verification.orElse(null), verification.isPresent() ? findRemaining(tenantId) : null);
    }

    private RemainingRides findRemaining(String tenantId) {
        boolean hasLinked = rides.hasLinked(tenantId);
        // 볼 수 있는 대여는 모두 회원과 연결돼 있다. 연결된 것이 없으면 다시 읽지 않는다
        return new RemainingRides(
                hasLinked,
                hasLinked
                        && rides.hasViewable(
                                tenantId, RideVisibility.at(databaseTime.now().atZone(KOREA))));
    }
}
