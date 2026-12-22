package com.moduta.common.core.testing;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.Clock;

/** 시험 자료에 쓰는 번호 */
public final class TestNumbers {

    public static final TenantId SEOUL = new TenantId("001");
    public static final TenantId DAEJEON = new TenantId("002");

    private static final BusinessNumbers NUMBERS = new BusinessNumbers(Clock.systemUTC());

    private TestNumbers() {}

    public static String next() {
        return NUMBERS.next();
    }

    public static String next(TenantId tenantId) {
        return NUMBERS.next(tenantId);
    }
}
