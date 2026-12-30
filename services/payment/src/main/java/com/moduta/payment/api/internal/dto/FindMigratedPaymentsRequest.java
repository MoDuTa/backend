package com.moduta.payment.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.payment.api.UuidV7;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

/** API-PAY-16 기존 서비스 결제 저장 결과 조회. 상한을 넘으면 다른 오류 코드로 답하므로 기능이 센다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FindMigratedPaymentsRequest implements TenantScopedRequest {

    @NotNull
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    @NotEmpty
    @UniqueElements
    private List<@NotNull @Pattern(regexp = UuidV7.PATTERN) String> reflectRequestIds = List.of();
}
