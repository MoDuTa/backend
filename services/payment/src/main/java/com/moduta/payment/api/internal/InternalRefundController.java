package com.moduta.payment.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.payment.api.internal.dto.RefundPaymentRequest;
import com.moduta.payment.api.internal.dto.RefundPaymentResponse;
import com.moduta.payment.api.internal.mapper.InternalRefundApiMapper;
import com.moduta.payment.application.refund.RefundPayment;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-06 결제 환불. */
@RestController
@RequestMapping("/internal/payment/refunds")
@RequiredArgsConstructor
public class InternalRefundController {

    private final RefundPayment refundPayment;
    private final InternalRefundApiMapper mapper;

    /** API-PAY-08 결제 환불. 새로 접수하면 201, 같은 환불 사유 번호의 기존 환불이면 200. 카드 취소의 결과는 기다리지 않는다 */
    @PostMapping
    @AllowedCallers(ServiceModule.BILLING)
    public ResponseEntity<ApiResponse<RefundPaymentResponse>> refundPayment(
            @Valid @RequestBody RefundPaymentRequest request) {
        RefundPaymentResult result = refundPayment.execute(mapper.toCommand(request));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toResponse(result.getRefund())));
    }
}
