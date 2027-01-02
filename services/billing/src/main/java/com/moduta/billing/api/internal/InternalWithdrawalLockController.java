package com.moduta.billing.api.internal;

import com.moduta.billing.api.internal.dto.LockWithdrawalRequest;
import com.moduta.billing.api.internal.dto.LockWithdrawalResponse;
import com.moduta.billing.api.internal.mapper.InternalWithdrawalLockApiMapper;
import com.moduta.billing.application.withdrawal.LockWithdrawal;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-13 회원 탈퇴 전 청구 확인. account만 부른다. 해제와 확정은 이벤트로 받는다. */
@RestController
@RequestMapping("/internal/billing/withdrawal-locks")
@AllowedCallers(ServiceModule.ACCOUNT)
@RequiredArgsConstructor
public class InternalWithdrawalLockController {

    private final LockWithdrawal lockWithdrawal;
    private final InternalWithdrawalLockApiMapper mapper;

    /** API-BIL-23 탈퇴 잠금 */
    @PostMapping
    public ApiResponse<LockWithdrawalResponse> lockWithdrawal(
            IdempotencyKey key, @Valid @RequestBody LockWithdrawalRequest request) {
        if (!key.value().equals(request.getUserId() + ":" + request.getWithdrawalRequestId())) {
            throw new BusinessException(BillingErrorCode.BIL_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(lockWithdrawal.execute(mapper.toCommand(request))));
    }
}
