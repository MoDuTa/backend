package com.moduta.rental.regional.api.me.dto;

import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 단말 증거 하나. {@code clientRef}는 응답과 짝짓는 데만 쓴다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeviceEvidenceRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String clientRef;

    @NotNull
    private @Nullable EvidenceKind kind;

    /** 봉인된 사건 기록은 쌓인 만큼 커진다. 크기는 Gateway의 본문 한도로만 막는다. */
    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    @Size(max = 200)
    private @Nullable String signature;
}
