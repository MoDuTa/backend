package com.moduta.account.api.publicapi;

import com.moduta.account.application.signup.RegisterCitizenPhone;
import com.moduta.common.core.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-32 시민 전화번호 변경 A1 */
@RestController
@RequiredArgsConstructor
public class PhoneRegistrationController {
    private final RegisterCitizenPhone register;

    // API-ACC-91 번호가 떼인 계정의 새 번호 등록
    @PostMapping("/account/phone-registrations")
    public ApiResponse<?> register(@RequestBody RegisterCitizenPhone.Command command) {
        return ApiResponse.of(register.execute(command));
    }
}
