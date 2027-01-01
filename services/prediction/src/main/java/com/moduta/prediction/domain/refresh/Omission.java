package com.moduta.prediction.domain.refresh;

import org.jspecify.annotations.Nullable;

/**
 * 입력이나 응답에서 뺀 대여소 또는 센터 하나.
 *
 * @param centerId 대여소를 뺐으면 그 대여소의 담당 센터. 모르면 null
 * @param stationId 센터를 통째로 뺐으면 null
 */
public record Omission(
        OmissionReason reason,
        @Nullable String centerId,
        @Nullable String stationId) {

    public Omission {
        if (reason.isCenterReason() ? centerId == null || stationId != null : stationId == null) {
            throw new IllegalArgumentException("누락 사유와 대상이 맞지 않습니다: " + reason);
        }
    }

    public static Omission ofStation(OmissionReason reason, @Nullable String centerId, String stationId) {
        return new Omission(reason, centerId, stationId);
    }

    public static Omission ofCenter(OmissionReason reason, String centerId) {
        return new Omission(reason, centerId, null);
    }
}
