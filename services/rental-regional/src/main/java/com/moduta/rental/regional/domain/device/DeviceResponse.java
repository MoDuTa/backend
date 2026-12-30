package com.moduta.rental.regional.domain.device;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 허가 토큰에 단말이 서명해 답한 값(API 명세서 1.3 {@code deviceResponse}).
 *
 * @param issueNo 답한 토큰의 발급 번호. 세션 종료 증거면 null
 * @param deviceNonce 단말 난수. 상태 확인이거나 이미 해제를 실행한 요청이면 null
 * @param ephemeralPublicKey 단말 임시 공개키(Base64). 난수가 없으면 null
 * @param unlock 이 요청의 해제 실행 기록. 단말이 원문을 지운 사건도 더해 판단한다
 * @param events 아직 원문이 있는 최근 사건
 */
public record DeviceResponse(
        Purpose purpose,
        String bikeNo,
        String requestId,
        @Nullable Integer issueNo,
        @Nullable String deviceNonce,
        @Nullable String ephemeralPublicKey,
        boolean isOpen,
        UnlockRecord unlock,
        List<DeviceEvent> events,
        DeviceTime sentAt) {

    /** 응답을 만든 까닭 */
    public enum Purpose {
        RENT,
        TEMP_UNLOCK,
        STATUS_CHECK,
        SESSION_END
    }
}
