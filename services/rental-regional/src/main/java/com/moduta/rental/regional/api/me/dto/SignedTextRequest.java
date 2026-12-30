package com.moduta.rental.regional.api.me.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 단말이 서명한 값(API 명세서 1.3) */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignedTextRequest {

    /** 봉인된 사건 기록은 쌓인 만큼 커진다. 크기는 Gateway의 본문 한도로만 막는다. */
    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    @Size(max = 200)
    private @Nullable String signature;
}
