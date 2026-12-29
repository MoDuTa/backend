package com.moduta.account.application.signup;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-ACC-06 시민 비밀번호 재설정 문자 확인 시작 */
@Service
@RequiredArgsConstructor
public class StartPasswordReset {
    private final StartPhoneChallenge challenges;

    public StartPhoneChallenge.Challenge execute(String phone) {
        return challenges.issue(phone, StartPhoneChallenge.Purpose.RESET);
    }
}
