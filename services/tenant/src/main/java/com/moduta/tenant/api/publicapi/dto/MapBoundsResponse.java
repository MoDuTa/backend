package com.moduta.tenant.api.publicapi.dto;

import java.math.BigDecimal;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MapBoundsResponse {
    private final BigDecimal southLatitude;
    private final BigDecimal westLongitude;
    private final BigDecimal northLatitude;
    private final BigDecimal eastLongitude;
}
