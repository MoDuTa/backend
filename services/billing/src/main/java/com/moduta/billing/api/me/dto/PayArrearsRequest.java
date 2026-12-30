package com.moduta.billing.api.me.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

/** API-BIL-07 미납 요금 납부 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PayArrearsRequest {

    @NotBlank
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    /** 생략하면 그 지자체의 본인 미납 전체 */
    @Size(min = 1, max = 100)
    @UniqueElements
    private @Nullable List<@NotBlank @Size(max = 40) String> arrearsIds;
}
