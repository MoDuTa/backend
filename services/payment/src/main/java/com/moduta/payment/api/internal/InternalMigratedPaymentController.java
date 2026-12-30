package com.moduta.payment.api.internal;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.payment.api.internal.dto.FindMigratedPaymentsRequest;
import com.moduta.payment.api.internal.dto.FindMigratedPaymentsResponse;
import com.moduta.payment.api.internal.dto.SaveMigratedPaymentRequest;
import com.moduta.payment.api.internal.dto.SaveMigratedPaymentResponse;
import com.moduta.payment.api.internal.mapper.InternalMigratedPaymentApiMapper;
import com.moduta.payment.application.migration.FindMigratedPayments;
import com.moduta.payment.application.migration.SaveMigratedPayment;
import com.moduta.payment.domain.PaymentErrorCode;
import jakarta.validation.Valid;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-10 기존 서비스 결제 저장. 자기 지역의 integration만 부른다. */
@RestController
@RequestMapping("/internal/payment/migrated-payments")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
public class InternalMigratedPaymentController {

    private final SaveMigratedPayment saveMigratedPayment;
    private final FindMigratedPayments findMigratedPayments;
    private final InternalMigratedPaymentApiMapper mapper;

    /** API-PAY-15 기존 서비스 결제 저장. 멱등 키는 반영 요청 번호다. */
    @PostMapping
    public ApiResponse<SaveMigratedPaymentResponse> saveMigratedPayment(
            @RequestHeader(name = ModutaHeaders.IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody SaveMigratedPaymentRequest request) {
        if (!Objects.equals(idempotencyKey, request.getReflectRequestId())) {
            throw new BusinessException(PaymentErrorCode.PAY_IDEMPOTENCY_KEY_MISMATCH);
        }
        return ApiResponse.of(mapper.toResponse(saveMigratedPayment.execute(mapper.toCommand(request))));
    }

    /** API-PAY-16 기존 서비스 결제 저장 결과 조회. 번호 목록을 본문으로 받으려고 POST를 쓰는 조회다. */
    @PostMapping("/result-queries")
    public ApiResponse<FindMigratedPaymentsResponse> findMigratedPayments(
            @Valid @RequestBody FindMigratedPaymentsRequest request) {
        return ApiResponse.of(mapper.toResponse(findMigratedPayments.execute(
                Objects.requireNonNull(request.getTenantId()), request.getReflectRequestIds())));
    }
}
