package com.moduta.billing.domain.arrears;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** 요청의 상태는 확인 중일 때만 바뀐다. 바뀐 행이 1인 쪽만 이어지는 처리를 한다(ERD 3.12). */
public interface ArrearsPaymentRepositoryCustom {

    /**
     * 요청과 담을 미납을 함께 넣는다.
     *
     * @param targets 담을 미납. 이 순서로 payment에 준다
     */
    void insert(ArrearsPayment payment, List<Arrears> targets);

    /** 진행 중인 요청을 안내받은 다른 요청의 고유값을 그 요청에 연결한다(ERD 3.25). 회원 행을 먼저 잡는다. */
    void linkRequestKey(String requestId, String userId, String requestKey);

    /** 결제 번호를 받았다. 결제 결과가 먼저 반영됐으면 0 */
    int savePaymentIdIfAwaiting(String requestId, String paymentId, OffsetDateTime nextCheckAt);

    /** 시민에게 확인 중으로 안내한다. 그사이 결제 번호를 받았거나 끝났으면 0 */
    int markDelayGuidedIfAwaiting(String requestId);

    int applyIfChecking(String requestId, String paymentId, OffsetDateTime closedAt);

    /** 결제 항목 번호를 남긴다. 차액 환불이 쓴다. */
    void savePaymentItemId(String requestId, String arrearsId, String paymentItemId);

    /** 결제가 성공하지 못하고 끝났다. */
    int endIfChecking(String requestId, String paymentId, OffsetDateTime closedAt);

    /**
     * 결제가 만들어지지 않아 끝낸다.
     *
     * @return 끝낸 요청을 확인 중으로 안내한 적이 있는지. 끝내지 않았으면 비어 있다. 결제 번호가 있는 요청은 그 결제의 결과로만 끝난다
     */
    Optional<Boolean> endRejectedIfAwaiting(String requestId, OffsetDateTime closedAt);
}
