package com.moduta.policy.api.consent;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.policy.application.consent.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** F-POL-04 가입 제시 목록 발급, F-POL-09 가입 필수 동의 기록 */
@RestController
@RequiredArgsConstructor
public class ConsentController {
    private final PresentConsent presentation;
    private final RecordConsent recordConsent;

    @PostMapping("/policy/signup-presentations")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ApiResponse<?> present(@RequestBody PresentConsent.Flow flow) {
        return ApiResponse.of(presentation.execute(flow));
    }

    @PostMapping("/internal/policy/signup-consents")
    @AllowedCallers(ServiceModule.ACCOUNT)
    public ApiResponse<?> record(@RequestBody RecordConsent.Command c) {
        return ApiResponse.of(recordConsent.execute(c));
    }
}
