package com.moduta.billing.api.me;

import com.moduta.billing.api.me.dto.CheckPurchaseEligibilityResponse;
import com.moduta.billing.api.me.dto.GetPassGuideResponse;
import com.moduta.billing.api.me.dto.MyPassResponse;
import com.moduta.billing.api.me.dto.PurchasePassRequest;
import com.moduta.billing.api.me.dto.PurchasePassResponse;
import com.moduta.billing.api.me.dto.RefundPassResponse;
import com.moduta.billing.api.me.mapper.MePassApiMapper;
import com.moduta.billing.application.pass.CheckPurchaseEligibility;
import com.moduta.billing.application.pass.GetPassGuide;
import com.moduta.billing.application.pass.ListMyPasses;
import com.moduta.billing.application.pass.PurchasePass;
import com.moduta.billing.application.pass.RefundPass;
import com.moduta.billing.application.pass.dto.ListMyPassesQuery;
import com.moduta.billing.application.pass.dto.MyPassCursor;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.application.pass.dto.MyPassScope;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-BIL-01 이용권 구매 가능 여부 확인, F-BIL-02 이용권 구매 및 발급, F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회, F-BIL-04 이용권 환불. 시민
 * 본인만 다룬다.
 */
@RestController
@RequestMapping("/me/billing")
@RequiredArgsConstructor
public class MePassController {

    private static final String TENANT_ID = "[0-9]{3}";

    private final CheckPurchaseEligibility checkPurchaseEligibility;
    private final PurchasePass purchasePass;
    private final ListMyPasses listMyPasses;
    private final GetPassGuide getPassGuide;
    private final RefundPass refundPass;
    private final MePassApiMapper mapper;
    private final CursorCodec cursors;

    /** API-BIL-01 이용권 구매 가능 여부 확인 */
    @GetMapping("/purchase-eligibility")
    public ApiResponse<CheckPurchaseEligibilityResponse> checkPurchaseEligibility(
            @RequestParam @Pattern(regexp = TENANT_ID) String tenantId,
            @RequestParam @NotBlank @Size(max = 40) String productId,
            CurrentUser user) {
        return ApiResponse.of(
                mapper.toEligibilityResponse(checkPurchaseEligibility.execute(user.userId(), tenantId, productId)));
    }

    /** API-BIL-02 이용권 구매 요청 */
    @PostMapping("/orders")
    public ResponseEntity<ApiResponse<PurchasePassResponse>> purchasePass(
            IdempotencyKey key, @Valid @RequestBody PurchasePassRequest request, CurrentUser user) {
        PurchasePassResult result = purchasePass.execute(mapper.toCommand(user.userId(), key.value(), request));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toPurchaseResponse(result)));
    }

    /** API-BIL-03 내 이용권 목록 */
    @GetMapping("/passes")
    public PageResponse<MyPassResponse> listMyPasses(
            @RequestParam(required = false) @Pattern(regexp = TENANT_ID) @Nullable String tenantId,
            @RequestParam(defaultValue = "ALL") MyPassScope scope,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        @Nullable MyPassCursor after = cursors.decode(cursor, MyPassCursor.class, tenantId, scope);
        PageSlice<MyPassResult, MyPassCursor> page = listMyPasses.execute(ListMyPassesQuery.builder()
                .userId(user.userId())
                .tenantId(tenantId)
                .scope(scope)
                .after(after)
                .size(size)
                .build());
        return PageResponse.of(
                page.items().stream().map(mapper::toResponse).toList(),
                cursors.encode(page.nextKey(), tenantId, scope),
                page.size());
    }

    /** API-BIL-04 선택 지자체의 구매·대여 안내 */
    @GetMapping("/pass-guide")
    public ApiResponse<GetPassGuideResponse> getPassGuide(
            @RequestParam(required = false) @Pattern(regexp = "|" + TENANT_ID) @Nullable String tenantId,
            CurrentUser user) {
        if (tenantId == null || tenantId.isEmpty()) {
            throw new BusinessException(BillingErrorCode.BIL_TENANT_REQUIRED);
        }
        return ApiResponse.of(mapper.toGuideResponse(getPassGuide.execute(user.userId(), tenantId)));
    }

    /** API-BIL-05 이용권 환불 요청. 새로 접수하면 201, 같은 요청의 기존 환불이면 200. 거절과 확인 중도 상태로 답한다 */
    @PostMapping("/passes/{passId}/refunds")
    public ResponseEntity<ApiResponse<RefundPassResponse>> refundPass(
            @PathVariable @Size(max = 40) String passId, IdempotencyKey key, CurrentUser user) {
        RefundPassResult result = refundPass.execute(mapper.toRefundCommand(user.userId(), key.value(), passId));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toRefundResponse(result)));
    }
}
