package com.moduta.billing.api.me;

import com.moduta.billing.api.me.dto.GetPaymentResultResponse;
import com.moduta.billing.api.me.mapper.MePaymentResultApiMapper;
import com.moduta.billing.application.payment.GetPaymentResult;
import com.moduta.billing.application.payment.dto.GetPaymentResultQuery;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-08 결제별 청구 반영 결과 조회. 시민 본인의 결제만 답한다. */
@RestController
@RequestMapping("/me/billing")
@RequiredArgsConstructor
public class MePaymentResultController {

    private final GetPaymentResult getPaymentResult;
    private final MePaymentResultApiMapper mapper;

    /** API-BIL-10 결제별 청구 반영 결과 조회 */
    @GetMapping("/payment-results")
    public ApiResponse<GetPaymentResultResponse> getPaymentResult(
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String paymentId,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String orderId,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String arrearsPaymentId,
            CurrentUser user) {
        if (Stream.of(paymentId, orderId, arrearsPaymentId)
                        .filter(Objects::nonNull)
                        .count()
                != 1) {
            throw new BusinessException(BillingErrorCode.BIL_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(getPaymentResult.execute(GetPaymentResultQuery.builder()
                .userId(user.userId())
                .paymentId(paymentId)
                .orderId(orderId)
                .arrearsPaymentId(arrearsPaymentId)
                .build())));
    }
}
