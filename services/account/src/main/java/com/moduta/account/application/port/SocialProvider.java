package com.moduta.account.application.port;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결 */
public interface SocialProvider {
    String authorizeUrl(String provider, String state);

    String subject(String provider, String state, String code);
}
