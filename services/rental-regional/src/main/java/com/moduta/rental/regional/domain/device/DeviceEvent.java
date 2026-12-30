package com.moduta.rental.regional.domain.device;

import org.jspecify.annotations.Nullable;

/**
 * 단말이 서명한 사건 한 건(API 명세서 1.3).
 *
 * @param eventSeq 그 단말의 사건 순번. 1부터 시작한다
 * @param rentalId 대여 번호. 대여 없이 잠근 잠금 결과에서만 null
 * @param requestId 요청 번호. 해제 실행과 해제 결과에만 있다
 * @param content 종류마다 다른 내용(JSON)
 * @param unlock 해제 실행과 해제 결과의 내용을 푼 값. 다른 종류면 null
 * @param sessionUnlock 세션 키로 푼 임시잠금 해제의 결과. 다른 종류면 null
 * @param lock 잠금 결과의 내용을 푼 값. 다른 종류면 null
 */
public record DeviceEvent(
        long eventSeq,
        DeviceEventType type,
        @Nullable String rentalId,
        @Nullable String requestId,
        DeviceTime time,
        String content,
        @Nullable UnlockRecord unlock,
        @Nullable UnlockResult sessionUnlock,
        @Nullable LockRecord lock) {

    /** @throws IllegalArgumentException 그 종류에 있어야 할 값이 없거나 없어야 할 값이 있을 때 */
    public DeviceEvent {
        if (type.hasRequestId() != (requestId != null)
                || type.hasRequestId() != (unlock != null)
                || (type == DeviceEventType.TEMP_UNLOCK) != (sessionUnlock != null)
                || (type == DeviceEventType.LOCK_RESULT) != (lock != null)
                || (rentalId == null && type != DeviceEventType.LOCK_RESULT)) {
            throw new IllegalArgumentException("사건 종류와 내용이 맞지 않습니다: " + type);
        }
    }

    /** 대여를 시작하는 해제의 사건인지. 임시잠금 해제는 요청 번호가 대여 번호와 다르다. */
    public boolean isRentUnlock() {
        return requestId != null && requestId.equals(rentalId);
    }
}
