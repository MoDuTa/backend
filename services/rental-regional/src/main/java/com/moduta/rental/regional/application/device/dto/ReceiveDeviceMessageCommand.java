package com.moduta.rental.regional.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 단말이 LTE로 보낸 메시지(API-RNT-11, API-RNT-12). 서명 대상과 서명은 Base64 그대로다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReceiveDeviceMessageCommand {
    private final String bikeNo;
    private final String deviceKey;
    private final String signedPayload;
    private final String signature;
    private final List<SignedEvent> events;

    /** 메시지에 실린 사건 하나 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class SignedEvent {
        private final String signedPayload;
        private final String signature;
    }
}
