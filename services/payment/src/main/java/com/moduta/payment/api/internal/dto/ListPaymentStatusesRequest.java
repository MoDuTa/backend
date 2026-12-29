package com.moduta.payment.api.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** API-PAY-09 결제 상태 여러 건 조회. 발급한 적 없는 모양의 번호는 거절하지 않고 '없음'으로 답해 나머지 번호의 답을 막지 않는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ListPaymentStatusesRequest {

    @NotEmpty
    private List<@NotBlank @Size(max = 40) String> paymentIds = List.of();
}
