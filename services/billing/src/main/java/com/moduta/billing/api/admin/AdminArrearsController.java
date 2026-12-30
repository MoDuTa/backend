package com.moduta.billing.api.admin;

import com.moduta.billing.api.admin.dto.ArrearsUsersResponse;
import com.moduta.billing.api.admin.dto.ReceivableResponse;
import com.moduta.billing.api.admin.dto.TenantRentalChargeResponse;
import com.moduta.billing.api.admin.dto.UserArrearsResponse;
import com.moduta.billing.api.admin.mapper.AdminArrearsApiMapper;
import com.moduta.billing.api.dto.PagedResponse;
import com.moduta.billing.api.dto.RentalChargesRequest;
import com.moduta.billing.application.arrears.GetReceivable;
import com.moduta.billing.application.arrears.GetUserArrears;
import com.moduta.billing.application.arrears.ListArrearsUsers;
import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ArrearsUserCursor;
import com.moduta.billing.application.arrears.dto.ArrearsUsersResult;
import com.moduta.billing.application.arrears.dto.GetUserArrearsQuery;
import com.moduta.billing.application.arrears.dto.ListArrearsUsersQuery;
import com.moduta.billing.application.arrears.dto.UserArrearsResult;
import com.moduta.billing.application.charge.FindRentalCharges;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-BIL-07 대여별 청구 상태 조회, F-BIL-09 지자체 이용자 미납 현황과 미수금 조회. 지자체 MASTER·GENERAL만 쓰고, 역할은 Gateway가 확인한다.
 *
 * <p>대상 지자체는 요청 값이 아니라 요청한 사람의 소속으로 정한다.
 */
@RestController
@RequestMapping("/admin/billing")
@RequiredArgsConstructor
public class AdminArrearsController {

    private final FindRentalCharges findRentalCharges;
    private final ListArrearsUsers listArrearsUsers;
    private final GetUserArrears getUserArrears;
    private final GetReceivable getReceivable;
    private final AdminArrearsApiMapper mapper;
    private final CursorCodec cursors;

    /** API-BIL-09 대여별 청구 상태 조회(지자체 관리자) */
    @PostMapping("/rental-charge-queries")
    public ApiResponse<List<TenantRentalChargeResponse>> findRentalCharges(
            @Valid @RequestBody RentalChargesRequest request, CurrentUser user) {
        return ApiResponse.of(
                findRentalCharges
                        .execute(FindRentalChargesQuery.ofTenant(tenantOf(user), request.getRentalIds()))
                        .stream()
                        .map(mapper::toResponse)
                        .toList());
    }

    /** API-BIL-11 지자체 이용자별 미납 조회 */
    @GetMapping("/arrears-users")
    public PagedResponse<ArrearsUsersResponse> listArrearsUsers(
            @RequestParam(defaultValue = "UNPAID") ArrearsScope status,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String userId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        ArrearsUsersResult result = listArrearsUsers.execute(ListArrearsUsersQuery.builder()
                .tenantId(tenantOf(user))
                .userId(userId)
                .scope(status)
                .after(cursors.decode(cursor, ArrearsUserCursor.class, status, userId))
                .size(size)
                .build());
        return PagedResponse.of(
                mapper.toResponse(result),
                cursors.encode(result.getPage().nextKey(), status, userId),
                result.getPage().size());
    }

    /** API-BIL-12 회원의 미납 건별 상세(지자체 관리자) */
    @GetMapping("/arrears-users/{userId}")
    public PagedResponse<UserArrearsResponse> getUserArrears(
            @PathVariable @Size(max = 40) String userId,
            @RequestParam(defaultValue = "UNPAID") ArrearsScope status,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        UserArrearsResult result = getUserArrears.execute(GetUserArrearsQuery.builder()
                .tenantId(tenantOf(user))
                .userId(userId)
                .scope(status)
                .after(cursors.decode(cursor, ArrearsCursor.class, status, userId))
                .size(size)
                .build());
        return PagedResponse.of(
                mapper.toResponse(result),
                cursors.encode(result.getPage().nextKey(), status, userId),
                result.getPage().size());
    }

    /** API-BIL-13 지자체 현재 미수금 조회 */
    @GetMapping("/receivables")
    public ApiResponse<ReceivableResponse> getReceivable(CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(getReceivable.execute(tenantOf(user))));
    }

    /** Gateway가 지자체 관리자만 넘기므로 소속은 늘 있다. 없으면 모든 지자체를 보여 주지 않고 멈춘다. */
    private static String tenantOf(CurrentUser user) {
        if (user.tenantId() == null) {
            throw new IllegalStateException("지자체 관리자의 소속 지자체가 없습니다");
        }
        return user.tenantId().value();
    }
}
