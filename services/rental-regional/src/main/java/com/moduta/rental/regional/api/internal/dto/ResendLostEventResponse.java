package com.moduta.rental.regional.api.internal.dto;

import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-46 복구용 이벤트 재전송 응답 */
@Getter
@AllArgsConstructor
public class ResendLostEventResponse {
    private final ResendStatus result;

    /** 다시 보낸 이벤트의 번호. 보내지 않았으면 null */
    private final @Nullable String resentEvent;
}
