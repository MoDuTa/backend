package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

public interface PassRepositoryCustom {

    /** 주문 하나에 이용권 한 장(유일 제약). 회원 행을 잡고, 주문을 완료로 바꾼 쪽만 넣는다. */
    void insert(Pass pass);

    /**
     * 만료·환불·소멸된 지난 이용권을 최근 발급순으로 읽는다.
     *
     * @param tenantId 정하지 않으면 전국
     * @param after 앞 쪽 마지막 이용권. 처음부터 읽으면 null
     */
    List<Pass> findPast(
            String userId, @Nullable String tenantId, OffsetDateTime now, @Nullable IssuedPosition after, int limit);

    /** 발급순 목록에서의 자리 */
    record IssuedPosition(OffsetDateTime issuedAt, String passId) {}
}
