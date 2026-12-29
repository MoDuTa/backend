package com.moduta.payment.api.internal.dto;

import com.moduta.payment.api.UuidV7;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.SourceType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-07 결제 생성. 금액이 0원 이하인지와 원 업무에 맞는 항목인지는 기능이 확인한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CreatePaymentRequest {

    @NotNull
    private @Nullable SourceType sourceType;

    @NotNull
    @Pattern(regexp = UuidV7.PATTERN)
    private @Nullable String sourceId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String userId;

    @NotNull
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    @NotEmpty
    private List<@NotNull @Valid Item> items = List.of();

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Item {

        @NotNull
        private @Nullable ItemType itemType;

        @NotNull
        @Pattern(regexp = UuidV7.PATTERN)
        private @Nullable String sourceItemId;

        @NotNull
        private @Nullable Integer amount;
    }
}
