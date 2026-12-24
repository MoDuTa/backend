package com.moduta.billing.domain.pass;

public interface PassUsageRepositoryCustom {

    /** 같은 대여 요청 번호가 이미 있으면 0. 먼저 온 기록은 바뀌지 않는다. */
    int insertIfAbsent(PassUsage usage);
}
