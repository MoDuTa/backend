package com.moduta.payment.domain.abnormalcancel;

import com.moduta.payment.domain.refund.DeclineReason;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 조건을 건 갱신. 바뀐 행 수를 돌려주며, 0이면 다른 쪽이 먼저 처리한 것이다(ERD 3.4). */
public interface AbnormalCancelRepositoryCustom {

    /** 결제 하나에 하나만 만든다. 이미 있으면 0이다. */
    int insertIfAbsent(AbnormalCancel cancel);

    /** 취소를 요청한다고 먼저 적는다. 읽은 뒤에 다른 쪽이 요청했으면 0이다. */
    int markCancelRequested(AbnormalCancel cancel, OffsetDateTime requestedAt, OffsetDateTime nextCheckAt);

    /**
     * 결과를 확정한다.
     *
     * @param result {@code CANCELED}나 {@code REJECTED}
     * @param declineReason 거절일 때만 있고, 받지 못했으면 null
     */
    int close(
            AbnormalCancel cancel,
            AbnormalCancelResult result,
            @Nullable DeclineReason declineReason,
            OffsetDateTime closedAt);

    /** 결과를 몰라 확인 횟수를 1 늘리고 다음 확인 시각을 미룬다. 읽은 뒤에 다른 쪽이 늘렸으면 0이다. */
    int postpone(AbnormalCancel cancel, OffsetDateTime nextCheckAt);

    /** 미결 경보를 보냈다고 적는다. 이미 보냈으면 0이다. */
    int markAlerted(AbnormalCancel cancel, OffsetDateTime alertedAt);
}
