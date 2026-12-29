package com.moduta.payment.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.payment.api.UuidV7;
import com.moduta.payment.api.me.dto.CancelPaymentResponse;
import com.moduta.payment.api.me.dto.GetMyPaymentResponse;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalRequest;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalResponse;
import com.moduta.payment.api.me.mapper.MePaymentApiMapper;
import com.moduta.payment.application.payment.CancelPayment;
import com.moduta.payment.application.payment.GetMyPayment;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-01 결제 승인 요청, F-PAY-02 결제 화면 취소, F-PAY-08 결제 상태 조회. 시민 본인의 결제만 다룬다. */
@RestController
@RequestMapping("/me/payment/payments")
@RequiredArgsConstructor
public class MePaymentController {

    private final RequestPaymentApproval requestPaymentApproval;
    private final CancelPayment cancelPayment;
    private final GetMyPayment getMyPayment;
    private final MePaymentApiMapper mapper;

    /** API-PAY-01 결제 승인 요청 */
    @PostMapping("/{paymentId}/approvals")
    public ApiResponse<RequestPaymentApprovalResponse> requestPaymentApproval(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String paymentId,
            @Valid @RequestBody RequestPaymentApprovalRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toApprovalResponse(
                requestPaymentApproval.execute(mapper.toCommand(paymentId, user.userId(), request))));
    }

    /** API-PAY-02 결제 화면 취소 */
    @PostMapping("/{paymentId}/cancellations")
    public ApiResponse<CancelPaymentResponse> cancelPayment(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String paymentId, CurrentUser user) {
        return ApiResponse.of(mapper.toCancelResponse(cancelPayment.execute(paymentId, user.userId())));
    }

    /** API-PAY-06 내 결제 상태 조회 */
    @GetMapping("/{paymentId}")
    public ApiResponse<GetMyPaymentResponse> getMyPayment(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String paymentId, CurrentUser user) {
        return ApiResponse.of(mapper.toGetResponse(getMyPayment.execute(paymentId, user.userId())));
    }
}
