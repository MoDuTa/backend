package com.moduta.simulator.domain.pg;

import java.time.OffsetDateTime;

/** 두 pod가 함께 처리해도 처음 결과만 남기는 쓰기. 바뀐 행 수를 돌려준다. */
public interface MockCancelRepositoryCustom {

    /** 같은 환불 번호가 이미 있으면 0. 처음 기록은 바뀌지 않는다. */
    int insertIfAbsent(MockCancel cancel);

    /** 보존 기간이 지난 취소 기록 중 승인된 결제가 없는 것을 지운다. 승인된 결제의 것을 지우면 같은 환불 번호가 다시 올 때 두 번 취소된다(ERD 6장). */
    int deleteWithoutApprovalBefore(OffsetDateTime limit);
}
