package com.moduta.prediction.domain.copy;

import org.jspecify.annotations.Nullable;

/** 받은 번호가 계약에 맞는지 확인한다. */
public final class LocalIds {

    private static final int MAX_LENGTH = 40;

    private LocalIds() {}

    /**
     * 자기 지자체의 대여소 번호({@code {지자체 번호}-{UUIDv7}})인지 확인한다.
     *
     * @throws IllegalArgumentException 비었거나 길거나 다른 지자체의 번호일 때
     */
    public static String requireStation(String tenantId, @Nullable String stationId) {
        if (stationId == null || stationId.length() > MAX_LENGTH || !stationId.startsWith(tenantId + "-")) {
            throw new IllegalArgumentException("이 지자체의 대여소 번호가 아닙니다: " + stationId);
        }
        return stationId;
    }

    /**
     * 비어 있지 않은 40자 이하의 번호인지 확인한다.
     *
     * @throws IllegalArgumentException 비었거나 길 때
     */
    public static String require(@Nullable String id) {
        if (id == null || id.isBlank() || id.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("번호가 계약과 다릅니다: " + id);
        }
        return id;
    }
}
