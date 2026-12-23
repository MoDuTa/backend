package com.moduta.simulator.domain.pg;

import java.time.OffsetDateTime;

/** 두 pod가 함께 처리해도 처음 결과만 남기는 쓰기. 바뀐 행 수를 돌려준다. */
public interface MockCancelRepositoryCustom {

    /** 같은 환불 번호가 이미 있으면 0. 처음 기록은 바뀌지 않는다. */
    int insertIfAbsent(MockCancel cancel);

    /** 보존 기간이 지난 취소 기록을 지운다. */
    int deleteProcessedBefore(OffsetDateTime limit);
}
