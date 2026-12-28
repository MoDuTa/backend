package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.SessionRequestType;
import com.moduta.simulator.domain.device.SignedValue;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-09 세션 키 요청 처리. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class HandleSessionRequestResult {

    /** API-SIM-15의 {@code result} */
    public enum Outcome {
        OK,
        NO_SESSION,
        SESSION_EXPIRED,
        REJECTED,
        NO_RESPONSE
    }

    /** 앱이 rental에 전달할 때의 {@code kind} */
    public enum EvidenceKind {
        EVENT,
        DEVICE_RESPONSE
    }

    private final Outcome result;
    /** 처리한 요청의 종류와 같다. 아래 두 값과 함께 {@code OK}일 때만 있다. */
    private final @Nullable SessionRequestType evidenceType;

    private final @Nullable EvidenceKind evidenceKind;
    private final @Nullable SignedValue evidence;
}
