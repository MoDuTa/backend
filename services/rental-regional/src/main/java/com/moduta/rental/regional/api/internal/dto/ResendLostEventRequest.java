package com.moduta.rental.regional.api.internal.dto;

import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-46 복구용 이벤트 재전송 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ResendLostEventRequest {

    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    @NotNull
    @Pattern(regexp = UUID_V7)
    private @Nullable String userId;

    @NotNull
    private @Nullable BlockReason blockReason;

    /** 앞 3자리가 이 지역인지는 기능이 확인한다 */
    @NotNull
    @Pattern(regexp = "[0-9]{3}-" + UUID_V7)
    private @Nullable String rentRequestId;
}
