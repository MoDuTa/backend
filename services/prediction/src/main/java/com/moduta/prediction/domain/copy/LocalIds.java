package com.moduta.prediction.domain.copy;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** 받은 번호가 계약에 맞는지 확인한다. */
public final class LocalIds {

    private static final int MAX_LENGTH = 40;

    /** station이 발급하는 {@code {지자체 번호}-{소문자 UUIDv7}}(Station API 명세서 1장) */
    private static final Pattern ISSUED_STATION =
            Pattern.compile("[0-9]{3}-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private LocalIds() {}

    /**
     * 자기 지자체의 대여소 번호인지 지자체 번호와 길이로 확인한다.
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
     * 자기 지자체의 대여소 번호이고 station이 발급한 형식인지까지 확인한다. 받은 목록에 없는 대여소의 값을 비우는 곳에서 쓴다. 틀린 번호를 받아들이면 그 대여소가 목록에 없는 것으로
     * 보여 저장한 값이 지워진다.
     *
     * @throws IllegalArgumentException 다른 지자체의 번호이거나 형식이 틀릴 때
     */
    public static String requireIssuedStation(String tenantId, @Nullable String stationId) {
        String checkedId = requireStation(tenantId, stationId);
        if (!ISSUED_STATION.matcher(checkedId).matches()) {
            throw new IllegalArgumentException("대여소 번호의 형식이 아닙니다: " + checkedId);
        }
        return checkedId;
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
