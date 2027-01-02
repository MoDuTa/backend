package com.moduta.rental.central.api;

/** 요청에서 받는 업무 번호의 형식 */
public final class NumberPattern {

    /** 회원 번호. UUIDv7 */
    public static final String USER_ID = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    public static final String TENANT_ID = "[0-9]{3}";

    /** 대여 요청 번호와 대여 번호. 지자체 번호를 앞에 붙인 UUIDv7 */
    public static final String RENT_REQUEST_ID = TENANT_ID + "-" + USER_ID;

    private NumberPattern() {}
}
