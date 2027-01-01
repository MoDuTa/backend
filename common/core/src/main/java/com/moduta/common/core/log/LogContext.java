package com.moduta.common.core.log;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * 모든 로그 줄에 붙는 값(디렉터리 설계 7.9). 개인정보와 토큰은 넣지 않는다.
 *
 * <p>서비스 이름은 넣지 않는다. {@code ecs} 형식이 {@code service.name}으로 남기며, 여기에도 {@code service}가 있으면 이름이 겹쳐 그 로그 줄이 출력되지 않는다.
 */
public final class LogContext {

    public static final String REQUEST_ID = "requestId";
    public static final String TENANT_ID = "tenantId";
    public static final String USER_ID = "userId";
    public static final String BUSINESS_ID = "businessId";
    /** 처리 중인 이벤트의 번호 */
    public static final String EVENT_ID = "eventId";

    public static final String EVENT_TYPE = "eventType";
    /** 돌고 있는 주기 작업의 잠금 이름 */
    public static final String JOB = "job";

    private static final List<String> KEYS =
            List.of(REQUEST_ID, TENANT_ID, USER_ID, BUSINESS_ID, EVENT_ID, EVENT_TYPE, JOB);

    private LogContext() {}

    public static void put(String key, @Nullable String value) {
        if (value == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }

    /** 기능이 다루는 주 업무 번호(대여 번호, 결제 번호 등). 기능 클래스가 처음에 넣는다. */
    public static void businessId(String businessId) {
        MDC.put(BUSINESS_ID, businessId);
    }

    /** 지금 처리 중인 요청 번호. 요청 밖이면 null이다. */
    public static @Nullable String requestId() {
        return MDC.get(REQUEST_ID);
    }

    /** 요청이나 작업 하나가 끝나면 부른다. */
    public static void clear() {
        KEYS.forEach(MDC::remove);
    }
}
