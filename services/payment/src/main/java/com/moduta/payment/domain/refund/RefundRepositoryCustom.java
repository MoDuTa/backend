package com.moduta.payment.domain.refund;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 조건을 건 갱신. 바뀐 행 수를 돌려주며, 0이면 다른 쪽이 먼저 처리한 것이다(ERD 3.3). */
public interface RefundRepositoryCustom {

    /** 같은 환불 사유 번호의 환불이 이미 있으면 0. 다른 pod가 저장하는 중이면 끝나기를 기다린다. */
    int insertIfAbsent(Refund refund);

    /** 취소를 요청한다고 먼저 적는다. 읽은 뒤에 다른 쪽이 요청했으면 0이다. */
    int markCancelRequested(Refund refund, OffsetDateTime requestedAt, OffsetDateTime nextCheckAt);

    int complete(Refund refund, OffsetDateTime completedAt);

    int fail(Refund refund, @Nullable DeclineReason declineReason, OffsetDateTime failedAt);

    /** 결과를 몰라 확인 횟수를 1 늘리고 다음 확인 시각을 미룬다. 읽은 뒤에 다른 쪽이 늘렸으면 0이다. */
    int postpone(Refund refund, OffsetDateTime nextCheckAt);

    /** 미결 경보를 보냈다고 적는다. 이미 보냈으면 0이다. */
    int markAlerted(Refund refund, OffsetDateTime alertedAt);
}
