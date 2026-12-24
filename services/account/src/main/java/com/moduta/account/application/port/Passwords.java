package com.moduta.account.application.port;

/** F-ACC-03 로그인 자격 검증 */
public interface Passwords {
    String hash(String password);

    boolean matches(String password, String phc);
}
