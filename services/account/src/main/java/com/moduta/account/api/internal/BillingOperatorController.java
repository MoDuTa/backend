package com.moduta.account.api.internal;

import com.moduta.account.application.staff.ListBillingOperators;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.page.CursorCodec;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-ACC-11 관리자 계정 발급·F-ACC-13 관리자 계정 변경 결과의 일일 대조. */
@RestController
@RequiredArgsConstructor
public class BillingOperatorController {
    private static final String PATH = "/internal/account/billing-operators";
    private final ListBillingOperators operators;
    private final CursorCodec cursors;
    private final CommonErrorCodes codes;

    /** API-ACC-64 청구 담당자 상태 목록. */
    @AllowedCallers(ServiceModule.BILLING)
    @GetMapping(PATH)
    public PageResponse<ListBillingOperators.Operator> list(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(name = "size", required = false) @Nullable String requestedSize) {
        int size;
        try {
            size = requestedSize == null ? 100 : Integer.parseInt(requestedSize);
        } catch (NumberFormatException e) {
            throw codes.exception(CommonError.INVALID_REQUEST);
        }
        var after = cursors.decode(cursor, UUID.class, PATH);
        if (cursor != null && (after == null || after.version() != 7 || after.variant() != 2)) {
            throw codes.exception(CommonError.INVALID_CURSOR);
        }
        var page = operators.execute(after == null ? null : after.toString(), size);
        return PageResponse.of(page.items(), cursors.encode(page.next(), PATH), size);
    }
}
