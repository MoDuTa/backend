package com.moduta.account.api.me;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.application.profile.ReadCitizenProfile;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-ACC-08 시민 내 정보 조회 · API-ACC-21. */
@RestController
@RequiredArgsConstructor
public class CitizenProfileController {
    private final ReadCitizenProfile profile;

    @GetMapping("/me/account")
    public ResponseEntity<ApiResponse<ReadCitizenProfile.Result>> read(CurrentUser user) {
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(ApiResponse.of(profile.execute(user.userId())));
        } catch (DataAccessException | TransactionException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }
}
