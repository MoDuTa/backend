package com.moduta.billing.domain.arrears;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** 미납의 상태는 진행 중인 결제 표시와 함께 조건을 걸어 바꾼다(ERD 3.11). */
public interface ArrearsRepositoryCustom {

    /** 대여 하나에 미납 하나다(유일 제약). */
    void insert(Arrears arrears);

    /** 이 결제 요청의 대상으로 잡는다. 미납이 아니거나 다른 결제에 들어 있으면 0 */
    int claimIfPayable(String arrearsId, String requestId);

    /** 납부 완료로 바꾼다. 이 결제 요청이 잡은 미납이 아니면 0 */
    int payIfClaimed(String arrearsId, String requestId, Payment payment);

    /** 결제가 성립하지 않아 잡은 미납을 모두 놓아준다. 금액과 상태는 그대로다. */
    int releaseClaimed(String requestId);

    /** 납부하기 전의 정정으로 금액을 줄인다. 미납이 아니거나 결제를 확인 중이면 0 */
    int reduceIfPayable(String arrearsId, int amount);

    /** 0원으로 정정된 미납을 취소한다. 미납이 아니거나 결제를 확인 중이면 0 */
    int cancelIfPayable(String arrearsId, OffsetDateTime canceledAt);

    /** 납부한 뒤의 정정으로 금액을 줄이고 돌려줄 금액을 더한다. 납부하지 않았거나 합계가 낸 금액을 넘으면 0 */
    int reduceIfPaid(String arrearsId, int amount, int refundAmount);

    /** 돌려준 금액을 더한다. 돌려주기로 한 금액을 넘으면 0 */
    int addRefundedIfRequested(String rentalId, int refundedAmount);

    /**
     * 회원의 미납을 지자체 번호, 발생 시각이 오래된 순서로 읽는다.
     *
     * @param tenantId 정하지 않으면 전국
     * @param isUnpaidOnly 납부 완료·취소를 뺄지
     * @param after 앞 쪽 마지막 미납. 처음부터 읽으면 null
     */
    List<Arrears> findOfUser(
            String userId, @Nullable String tenantId, boolean isUnpaidOnly, @Nullable ArrearsPosition after, int limit);

    /**
     * 한 지자체에서 미납이 있었던 회원의 합계를 회원 번호 순서로 읽는다. 읽는 사이 미납이 새로 생겨도 자리가 바뀌지 않는다.
     *
     * @param isUnpaidOnly 지금 미납이 있는 회원만 볼지
     * @param afterUserId 앞 쪽 마지막 회원. 처음부터 읽으면 null
     */
    List<UserUnpaidTotal> sumByUser(String tenantId, boolean isUnpaidOnly, @Nullable String afterUserId, int limit);

    /** 한 지자체에서 본 회원 한 명의 합계. 미납이 있었던 적이 없으면 비어 있다. */
    Optional<UserUnpaidTotal> sumOfUser(String tenantId, String userId);

    /** 미납을 낸 결제 */
    record Payment(String paymentId, String paymentItemId, int amount, OffsetDateTime paidAt) {}

    /** 회원의 미납 목록에서의 자리 */
    record ArrearsPosition(String tenantId, OffsetDateTime occurredAt, String arrearsId) {}
}
