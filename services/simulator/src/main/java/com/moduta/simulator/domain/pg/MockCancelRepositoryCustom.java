package com.moduta.simulator.domain.pg;

/** 두 pod가 함께 처리해도 처음 결과만 남기는 쓰기. 바뀐 행 수를 돌려준다. */
public interface MockCancelRepositoryCustom {

    /** 같은 환불 번호가 이미 있으면 0. 처음 기록은 바뀌지 않는다. */
    int insertIfAbsent(MockCancel cancel);
}
