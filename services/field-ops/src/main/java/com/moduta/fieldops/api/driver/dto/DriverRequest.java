package com.moduta.fieldops.api.driver.dto;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** F-FOP-05 배송기사 업무 세션 요청. */
public final class DriverRequest {
    private DriverRequest() {}

    public record Start(
            @Nullable BigDecimal latitude, @Nullable BigDecimal longitude) {}

    public record End(@Nullable String sessionId) {}
}
