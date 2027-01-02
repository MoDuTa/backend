package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

public interface PassRepositoryCustom {

    /** 주문이나 승계 요청 하나에 이용권 한 장(유일 제약). 회원 행을 잡고, 주문이나 승계 대기를 발급으로 바꾼 쪽만 넣는다. */
    void insert(Pass pass);

    /**
     * 사용이 확정된 대여로 유효 대여 횟수와 유효기간을 다시 정한다(R-BIL-03, D-BIL-15). 하나도 없으면 사용 전으로 돌아간다.
     *
     * <p>만료된 이용권이 다시 유효해지면 그사이 산 이용권과 함께 가진다(D-BIL-01).
     *
     * <p>만료 시각이 고정된 승계 이용권은 횟수만 바꾼다(D-BIL-30). 회원 행을 먼저 잡는다.
     */
    void refreshPeriod(String passId);

    /**
     * 탈퇴가 확정된 회원의 전국 이용권을 소멸시킨다. 이미 만료·환불된 것은 그대로 둔다. 회원 행을 먼저 잡는다.
     *
     * @param confirmedAt 탈퇴 확정 시각. 만료 전인지를 이 시각으로 보고 소멸 시각으로 남긴다(D-BIL-64)
     */
    void voidUnexpired(String userId, OffsetDateTime confirmedAt);

    /**
     * 탈퇴가 확정된 회원의 이용권이 다시 유효해졌으면 탈퇴 확정 시각으로 소멸시킨다(D-BIL-64). 탈퇴가 확정되지 않은 회원이면 바꾸지 않는다.
     *
     * <p>요금 없이 종료가 탈퇴 확정보다 늦게 와도 먼저 온 때와 결과가 같다. 회원 행을 먼저 잡는다.
     */
    void voidIfUnexpiredAtWithdrawal(String passId);

    /** 환불을 접수해 쓰지 못하게 한다. 발급 상태가 아니면 0. 회원 행을 먼저 잡는다. */
    int startRefundIfIssued(String passId);

    /** 환불이 끝난 이용권의 효력을 끝낸다. 환불 중이 아니면 0 */
    int refundIfRefunding(String passId, OffsetDateTime refundedAt);

    /** 환불하지 못한 이용권을 발급 상태로 되돌린다. 환불 중이 아니면 0 */
    int restoreIfRefunding(String passId);

    /**
     * 만료·환불·소멸된 지난 이용권을 최근 발급순으로 읽는다.
     *
     * @param tenantId 정하지 않으면 전국
     * @param after 앞 쪽 마지막 이용권. 처음부터 읽으면 null
     */
    List<Pass> findPast(
            String userId, @Nullable String tenantId, OffsetDateTime now, @Nullable IssuedPosition after, int limit);

    /**
     * 그 지자체의 만료 전 발급이나 환불 중 이용권을 가진 회원을 회원 번호 순서로 읽는다(F-BIL-22 2단계). 한 회원은 한 번만 나온다.
     *
     * @param afterUserId 이 회원 다음부터. 처음부터 읽으면 null
     */
    List<TenantPassHolder> findHolders(String tenantId, @Nullable String afterUserId, OffsetDateTime now, int limit);

    /** 발급순 목록에서의 자리 */
    record IssuedPosition(OffsetDateTime issuedAt, String passId) {}
}
