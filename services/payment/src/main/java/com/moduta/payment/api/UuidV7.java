package com.moduta.payment.api;

/** payment와 billing이 발급하는 소문자 UUIDv7 36자의 형식. */
public final class UuidV7 {

    public static final String PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    private UuidV7() {}
}
