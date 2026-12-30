package com.moduta.policy.api.me;

import static com.moduta.policy.domain.PolicyError.POL_CONSENT_HISTORY_UNAVAILABLE;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.consent.ReadConsentHistory;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-POL-03 내 가입 동의 이력 조회 */
@RestController
@RequiredArgsConstructor
public class MeConsentController {
    private final ReadConsentHistory history;

    // API-POL-05 내 가입 동의 이력
    @GetMapping("/me/policy/consents")
    public ApiResponse<?> listConsents(CurrentUser user) {
        try {
            return ApiResponse.of(history.execute(user.userId()));
        } catch (DataAccessException | TransactionException e) {
            throw POL_CONSENT_HISTORY_UNAVAILABLE.failure();
        }
    }
}
