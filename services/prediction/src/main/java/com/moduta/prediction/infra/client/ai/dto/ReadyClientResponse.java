package com.moduta.prediction.infra.client.ai.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** AI 서버의 준비 상태. 준비되지 않았어도 묶음 버전이 있으면 쓴다(D-PRD-40). */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReadyClientResponse {
    private @Nullable Boolean ready;
    private @Nullable List<String> missing;
    private @Nullable String bundleVersion;
    private @Nullable String truckPolicy;
    private @Nullable String reason;
}
