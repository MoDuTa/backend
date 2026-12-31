package com.moduta.rental.regional.application.rent;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.application.port.NotificationEventPort.Notice;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.NoticeSentRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-19 결과 확인 중 관리자 이관. 결과를 모르는 대여 요청을 관리자에게 넘기고, 허가값이 나가지 않은 채 버려진 대여 요청은 실패로 정한다.
 *
 * <p>대여 요청마다 트랜잭션을 나눠 한 건이 실패해도 나머지는 처리한다. 대여 요청을 잠근 뒤 다시 보므로 증거나 관리자의 처리가 먼저면 바꾸지 않는다.
 */
@Service
@RequiredArgsConstructor
public class EscalateRentRequests {

    /** 마지막 허가값을 준 뒤 관리자에게 넘길 때까지 기다리는 시간(기능명세서 0.5) */
    private static final Duration ESCALATE_AFTER = Duration.ofMinutes(10);

    /** 시도 마감 직전에 받은 승인이 중앙 rental과 billing의 답을 기다리는 여유(안, D-RNT-111) */
    private static final Duration ABANDONED_AFTER = Duration.ofSeconds(10);

    private static final Duration NOTICE_VALID = Duration.ofHours(24);
    private static final String NOTICE_TYPE = "ADMIN_CHECKING";

    private final RentRequestRepository requests;
    private final RentOutcomes outcomes;
    private final NoticeSentRepository notices;
    private final NotificationEventPort notifications;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        StepFailures failures = new StepFailures();
        OffsetDateTime now = now();
        runEach("관리자 이관", requests.findToEscalate(now.minus(ESCALATE_AFTER)), this::escalate, failures);
        runEach("버려진 대여 요청의 실패 확정", requests.findAbandoned(now.minus(ABANDONED_AFTER)), this::fail, failures);
        failures.throwIfAny();
    }

    private void runEach(
            String step,
            List<String> requestIds,
            BiConsumer<RentRequest, OffsetDateTime> action,
            StepFailures failures) {
        for (String requestId : requestIds) {
            failures.run(
                    step + " " + requestId,
                    () -> transaction.executeWithoutResult(status ->
                            action.accept(requests.findForUpdate(requestId).orElseThrow(), now())));
        }
    }

    private void escalate(RentRequest request, OffsetDateTime now) {
        String id = request.rentRequestId();
        if (requests.escalateIfPending(id, now.minus(ESCALATE_AFTER), now) == 0) {
            return;
        }
        // 탈퇴 확정으로 회원 번호를 지웠으면 받을 이용자가 없다(D-RNT-199)
        @Nullable String userId = request.userId();
        if (userId == null) {
            return;
        }
        String causeId = "%s:%s:1".formatted(id, NOTICE_TYPE);
        OffsetDateTime validUntil = now.plus(NOTICE_VALID);
        if (notices.insertIfAbsent(causeId, NOTICE_TYPE, id, validUntil) == 1) {
            notifications.requestAdminChecking(new Notice(causeId, id, userId, validUntil), request.bikeNo(), now);
        }
    }

    /** 단말이 열 수 있는 값이 나간 적이 없어 실패로 정해도 안전하다. 늦게 온 허가값 저장은 해제 대기 조건에 걸린다. */
    private void fail(RentRequest request, OffsetDateTime now) {
        if (request.isPending() && request.lastPermitAt() == null) {
            outcomes.fail(request, DecisionBasis.NO_PERMIT, FailReason.NO_PERMIT, null, now);
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
