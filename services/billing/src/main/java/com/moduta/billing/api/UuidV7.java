package com.moduta.billing.api;

/** 내부 API로 받는 소문자 UUIDv7 36자의 형식(공통 규격 1장). */
public final class UuidV7 {

    public static final String PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    private UuidV7() {}
}
