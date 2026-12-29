package com.moduta.payment.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.payment.api.internal.dto.CreatePaymentRequest;
import com.moduta.payment.api.internal.dto.CreatePaymentResponse;
import com.moduta.payment.api.internal.dto.ListPaymentStatusesRequest;
import com.moduta.payment.api.internal.dto.PaymentStatusResponse;
import com.moduta.payment.api.internal.mapper.InternalPaymentApiMapper;
import com.moduta.payment.application.payment.CreatePayment;
import com.moduta.payment.application.payment.ListPaymentStatuses;
import com.moduta.payment.application.payment.dto.CreatePaymentResult;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-05 결제 생성, F-PAY-08 결제 상태 조회의 여러 건. */
@RestController
@RequestMapping("/internal/payment")
@RequiredArgsConstructor
public class InternalPaymentController {

    private final CreatePayment createPayment;
    private final ListPaymentStatuses listPaymentStatuses;
    private final InternalPaymentApiMapper mapper;

    /** API-PAY-07 결제 생성. 새로 만들면 201, 같은 원 업무 번호의 기존 결제면 200 */
    @PostMapping("/payments")
    @AllowedCallers(ServiceModule.BILLING)
    public ResponseEntity<ApiResponse<CreatePaymentResponse>> createPayment(
            @Valid @RequestBody CreatePaymentRequest request) {
        CreatePaymentResult result = createPayment.execute(mapper.toCommand(request));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toResponse(result.getPayment())));
    }

    /** API-PAY-09 결제 상태 여러 건 조회. 번호 목록을 본문으로 받으려고 POST를 쓰는 조회다. */
    @PostMapping("/payment-status-queries")
    @AllowedCallers(ServiceModule.MILEAGE)
    public ApiResponse<List<PaymentStatusResponse>> listPaymentStatuses(
            @Valid @RequestBody ListPaymentStatusesRequest request) {
        return ApiResponse.of(mapper.toStatusResponses(listPaymentStatuses.execute(request.getPaymentIds())));
    }
}
