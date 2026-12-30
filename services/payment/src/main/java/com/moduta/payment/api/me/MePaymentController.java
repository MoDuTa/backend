package com.moduta.payment.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.payment.api.UuidV7;
import com.moduta.payment.api.me.dto.CancelPaymentResponse;
import com.moduta.payment.api.me.dto.GetMyPaymentResponse;
import com.moduta.payment.api.me.dto.ListMyPaymentsResponse;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalRequest;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalResponse;
import com.moduta.payment.api.me.mapper.MePaymentApiMapper;
import com.moduta.payment.application.payment.CancelPayment;
import com.moduta.payment.application.payment.GetMyPayment;
import com.moduta.payment.application.payment.ListMyPayments;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import com.moduta.payment.application.payment.dto.ListMyPaymentsCommand;
import com.moduta.payment.application.payment.dto.ListedPaymentResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-01 결제 승인 요청, F-PAY-02 결제 화면 취소, F-PAY-03 내 결제·환불 내역 조회, F-PAY-08 결제 상태 조회. 시민 본인의 결제만 다룬다. */
@RestController
@RequestMapping("/me/payment/payments")
@RequiredArgsConstructor
public class MePaymentController {

    private static final int MAX_SIZE = 100;
    private static final String DEFAULT_SIZE = "20";

    private final RequestPaymentApproval requestPaymentApproval;
    private final CancelPayment cancelPayment;
    private final ListMyPayments listMyPayments;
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

    /** API-PAY-03 내 결제·환불 내역 조회 */
    @GetMapping
    public PageResponse<ListMyPaymentsResponse> listMyPayments(
            @RequestParam(required = false) @Nullable String from,
            @RequestParam(required = false) @Nullable String to,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size,
            CurrentUser user) {
        PageSlice<ListedPaymentResult, String> page = listMyPayments.execute(ListMyPaymentsCommand.builder()
                .userId(user.userId())
                .from(from)
                .to(to)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toListResponse).items(), page.nextKey(), page.size());
    }

    /** API-PAY-06 내 결제 상태 조회 */
    @GetMapping("/{paymentId}")
    public ApiResponse<GetMyPaymentResponse> getMyPayment(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String paymentId, CurrentUser user) {
        return ApiResponse.of(mapper.toGetResponse(getMyPayment.execute(paymentId, user.userId())));
    }
}
