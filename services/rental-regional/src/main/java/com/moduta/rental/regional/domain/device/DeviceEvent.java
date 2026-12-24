package com.moduta.rental.regional.domain.device;

import org.jspecify.annotations.Nullable;

/**
 * 단말이 서명한 사건 한 건(API 명세서 1.3).
 *
 * @param eventSeq 그 단말의 사건 순번. 1부터 시작한다
 * @param rentalId 대여 번호. 대여 없이 잠근 잠금 결과에서만 null
 * @param requestId 요청 번호. 해제 실행과 해제 결과에만 있다
 * @param content 종류마다 다른 내용(JSON)
 */
public record DeviceEvent(
        long eventSeq,
        DeviceEventType type,
        @Nullable String rentalId,
        @Nullable String requestId,
        DeviceTime time,
        String content) {

    /** @throws IllegalArgumentException 그 종류에 있어야 할 번호가 없거나 없어야 할 번호가 있을 때 */
    public DeviceEvent {
        if (type.hasRequestId() != (requestId != null) || (rentalId == null && type != DeviceEventType.LOCK_RESULT)) {
            throw new IllegalArgumentException("사건 종류와 번호가 맞지 않습니다: " + type);
        }
    }
}
