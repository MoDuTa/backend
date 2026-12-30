package com.moduta.billing.api.me;

import com.moduta.billing.api.dto.PagedResponse;
import com.moduta.billing.api.dto.RentalChargesRequest;
import com.moduta.billing.api.me.dto.MyArrearsResponse;
import com.moduta.billing.api.me.dto.MyRentalChargeResponse;
import com.moduta.billing.api.me.dto.PayArrearsRequest;
import com.moduta.billing.api.me.dto.PayArrearsResponse;
import com.moduta.billing.api.me.mapper.MeArrearsApiMapper;
import com.moduta.billing.application.arrears.ListMyArrears;
import com.moduta.billing.application.arrears.PayArrears;
import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ListMyArrearsQuery;
import com.moduta.billing.application.arrears.dto.MyArrearsResult;
import com.moduta.billing.application.charge.FindRentalCharges;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-05 내 미납 내역 조회, F-BIL-06 미납 요금 납부, F-BIL-07 대여별 청구 상태 조회. 시민 본인만 다룬다. */
@RestController
@RequestMapping("/me/billing")
@RequiredArgsConstructor
public class MeArrearsController {

    private final ListMyArrears listMyArrears;
    private final PayArrears payArrears;
    private final FindRentalCharges findRentalCharges;
    private final MeArrearsApiMapper mapper;
    private final CursorCodec cursors;

    /** API-BIL-06 내 미납 내역 조회 */
    @GetMapping("/arrears")
    public PagedResponse<MyArrearsResponse> listMyArrears(
            @RequestParam(required = false) @Pattern(regexp = "[0-9]{3}") @Nullable String tenantId,
            @RequestParam(defaultValue = "UNPAID") ArrearsScope status,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        MyArrearsResult result = listMyArrears.execute(ListMyArrearsQuery.builder()
                .userId(user.userId())
                .tenantId(tenantId)
                .scope(status)
                .after(cursors.decode(cursor, ArrearsCursor.class, tenantId, status))
                .size(size)
                .build());
        return PagedResponse.of(
                mapper.toResponse(result),
                cursors.encode(result.getPage().nextKey(), tenantId, status),
                result.getPage().size());
    }

    /** API-BIL-07 미납 요금 납부 요청 */
    @PostMapping("/arrears-payments")
    public ResponseEntity<ApiResponse<PayArrearsResponse>> payArrears(
            IdempotencyKey key, @Valid @RequestBody PayArrearsRequest request, CurrentUser user) {
        ArrearsPaymentResult result = payArrears.execute(mapper.toCommand(user.userId(), key.value(), request));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toResponse(result)));
    }

    /** API-BIL-08 대여별 청구 상태 조회(본인) */
    @PostMapping("/rental-charge-queries")
    public ApiResponse<List<MyRentalChargeResponse>> findRentalCharges(
            @Valid @RequestBody RentalChargesRequest request, CurrentUser user) {
        return ApiResponse.of(
                findRentalCharges.execute(FindRentalChargesQuery.ofUser(user.userId(), request.getRentalIds())).stream()
                        .map(mapper::toResponse)
                        .toList());
    }
}
