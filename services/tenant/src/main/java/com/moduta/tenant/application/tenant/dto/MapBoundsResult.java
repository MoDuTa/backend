package com.moduta.tenant.application.tenant.dto;

import java.math.BigDecimal;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MapBoundsResult {
    private final BigDecimal southLatitude;
    private final BigDecimal westLongitude;
    private final BigDecimal northLatitude;
    private final BigDecimal eastLongitude;
}
