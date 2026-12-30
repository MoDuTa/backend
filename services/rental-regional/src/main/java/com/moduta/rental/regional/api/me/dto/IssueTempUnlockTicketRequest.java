package com.moduta.rental.regional.api.me.dto;

import com.moduta.rental.regional.domain.templock.TempUnlockReason;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-07 임시잠금 해제 시도권 발급 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IssueTempUnlockTicketRequest {

    @NotNull
    private @Nullable TempUnlockReason reason;
}
