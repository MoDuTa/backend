package com.moduta.rental.central.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.central.api.internal.dto.LockWithdrawalRequest;
import com.moduta.rental.central.api.internal.dto.LockWithdrawalResponse;
import com.moduta.rental.central.api.internal.mapper.InternalWithdrawalLockApiMapper;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-27 탈퇴 잠금(잠금). 해제와 확정은 이벤트로 받는다. */
@RestController
@RequestMapping("/internal/rental-history/withdrawal-locks")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.ACCOUNT)
public class InternalWithdrawalLockController {

    private final LockWithdrawal lockWithdrawal;
    private final InternalWithdrawalLockApiMapper mapper;

    /** API-RNT-51 탈퇴 잠금 */
    @PostMapping
    public ApiResponse<LockWithdrawalResponse> lockWithdrawal(@Valid @RequestBody LockWithdrawalRequest request) {
        return ApiResponse.of(mapper.toResponse(lockWithdrawal.execute(mapper.toCommand(request))));
    }
}
