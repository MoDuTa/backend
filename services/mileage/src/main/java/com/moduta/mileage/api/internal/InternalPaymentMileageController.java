package com.moduta.mileage.api.internal;

import static com.moduta.common.core.service.ServiceModule.PAYMENT;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.mileage.api.internal.dto.ReservePaymentMileageRequest;
import com.moduta.mileage.api.internal.dto.ReservePaymentMileageResponse;
import com.moduta.mileage.api.internal.mapper.InternalPaymentApiMapper;
import com.moduta.mileage.application.payment.ReservePaymentMileage;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-11 내부 결제 마일리지 보류 컨트롤러. */
@RestController
@RequestMapping("/internal/mileage")
@RequiredArgsConstructor
public class InternalPaymentMileageController {

    private final ReservePaymentMileage reservePaymentMileage;
    private final InternalPaymentApiMapper mapper;

    /** API-MIL-11 결제 마일리지 보류. */
    @AllowedCallers(PAYMENT)
    @PostMapping("/reservations")
    public ApiResponse<ReservePaymentMileageResponse> reserve(
            @RequestHeader(value = ModutaHeaders.IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
            @RequestBody ReservePaymentMileageRequest request) {
        ReservePaymentMileage.Result result = reservePaymentMileage.execute(
                idempotencyKey,
                new ReservePaymentMileage.Command(
                        request.paymentId(),
                        request.requestSeq() == null ? 0L : request.requestSeq(),
                        request.userId(),
                        request.tenantId(),
                        request.amount() == null ? 0 : request.amount()));
        return ApiResponse.of(mapper.toResponse(result));
    }
}
