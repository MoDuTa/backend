package com.moduta.payment.domain.payment;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 조건을 건 갱신. 바뀐 행 수를 돌려주며, 0이면 다른 쪽이 먼저 처리한 것이다(ERD 3.1). */
public interface PaymentRepositoryCustom {

    /** 같은 원 업무의 결제가 이미 있으면 0. 다른 pod가 저장하는 중이면 끝나기를 기다린다. */
    int insertIfAbsent(Payment payment);

    /** 결제 대기를 만료로 끝낸다. 읽은 뒤에 승인 요청이 왔으면 0이다. */
    int expire(Payment payment, OffsetDateTime closedAt);

    /**
     * 승인 중인 결제를 거래 조회의 결과로 끝낸다.
     *
     * @param result {@code SUCCEEDED}나 {@code FAILED}
     * @param lateCheckAt 늦은 승인을 다시 볼 시각. 거래 없음으로 끝낼 때만 있다
     */
    int closeApproving(
            Payment payment,
            PaymentStatus result,
            @Nullable FailReason failReason,
            @Nullable OffsetDateTime lateCheckAt,
            OffsetDateTime closedAt);

    /** 승인 중 결제의 확인 횟수를 1 늘리고 다음 확인 시각을 미룬다. 읽은 뒤에 다른 쪽이 늘렸으면 0이다. */
    int postponeCheck(Payment payment, OffsetDateTime nextCheckAt);

    /** 거래 없음으로 끝낸 결제의 확인 횟수를 1 늘리고 재조회 시각을 미룬다. 읽은 뒤에 재조회가 끝났으면 0이다. */
    int postponeLateCheck(Payment payment, OffsetDateTime lateCheckAt);

    /** 늦은 승인의 재조회를 마친다. */
    int finishLateCheck(Payment payment);

    /** 미결 경보를 보냈다고 적는다. 이미 보냈으면 0이다. */
    int markAlerted(Payment payment, OffsetDateTime alertedAt);
}
