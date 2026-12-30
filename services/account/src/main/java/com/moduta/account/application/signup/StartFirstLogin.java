package com.moduta.account.application.signup;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-ACC-30 이관 회원 첫 로그인 문자 확인 시작 */
@Service
@RequiredArgsConstructor
public class StartFirstLogin {
    private final StartPhoneChallenge challenges;

    public StartPhoneChallenge.Challenge execute(String phone) {
        return challenges.issue(phone, StartPhoneChallenge.Purpose.FIRST_LOGIN);
    }
}
