package com.moduta.rental.regional.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 앱이 보관하던 단말 증거의 전달 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeliverDeviceEvidenceCommand {

    private final String userId;
    private final String bikeNo;
    private final List<Evidence> evidences;

    /** 증거 하나. {@code clientRef}는 요청 안에서 겹치지 않는다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Evidence {
        private final String clientRef;
        private final EvidenceKind kind;
        private final String signedPayload;
        private final String signature;
    }
}
