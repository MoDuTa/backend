package com.moduta.payment.api.admin;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.payment.api.admin.dto.TenantPaymentResponse;
import com.moduta.payment.api.admin.dto.TenantRefundResponse;
import com.moduta.payment.api.admin.mapper.AdminPaymentApiMapper;
import com.moduta.payment.application.payment.ListTenantPayments;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.application.refund.ListTenantRefunds;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.payment.SourceType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-PAY-04 지자체 결제 내역 조회. 지자체 MASTER·GENERAL만 쓰고, 역할은 Gateway가 확인한다.
 *
 * <p>대상 지자체는 요청 값이 아니라 요청한 사람의 소속으로 정한다(R-PAY-05). 기간이 빠진 요청은 빈 값으로 받아 기간 오류로 답한다.
 */
@RestController
@RequestMapping("/admin/payment")
@RequiredArgsConstructor
public class AdminPaymentController {

    private static final int MAX_SIZE = 100;
    private static final String DEFAULT_SIZE = "20";

    private final ListTenantPayments listTenantPayments;
    private final ListTenantRefunds listTenantRefunds;
    private final AdminPaymentApiMapper mapper;

    /** API-PAY-04 지자체 결제 목록 */
    @GetMapping("/payments")
    public PageResponse<TenantPaymentResponse> listTenantPayments(
            @RequestParam(defaultValue = "") String from,
            @RequestParam(defaultValue = "") String to,
            @RequestParam(required = false) @Nullable PaymentStatus status,
            @RequestParam(required = false) @Nullable SourceType sourceType,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size,
            CurrentUser user) {
        PageSlice<TenantPaymentResult, String> page = listTenantPayments.execute(ListTenantPaymentsCommand.builder()
                .tenantId(tenantOf(user))
                .from(from)
                .to(to)
                .status(status)
                .sourceType(sourceType)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }

    /** API-PAY-05 지자체 환불 목록 */
    @GetMapping("/refunds")
    public PageResponse<TenantRefundResponse> listTenantRefunds(
            @RequestParam(defaultValue = "") String from,
            @RequestParam(defaultValue = "") String to,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size,
            CurrentUser user) {
        PageSlice<TenantRefundResult, String> page = listTenantRefunds.execute(ListTenantRefundsCommand.builder()
                .tenantId(tenantOf(user))
                .from(from)
                .to(to)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }

    /** Gateway가 지자체 관리자만 넘기므로 소속은 늘 있다. 없으면 모든 지자체를 보여 주지 않고 멈춘다. */
    private static String tenantOf(CurrentUser user) {
        if (user.tenantId() == null) {
            throw new IllegalStateException("지자체 관리자의 소속 지자체가 없습니다");
        }
        return user.tenantId().value();
    }
}
