package com.moduta.account.application.port;

import org.jspecify.annotations.Nullable;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-33 시민 계정 복구·F-ACC-36 시민 아이디 찾기. 요청마다 전달한 설치 증빙. */
public interface InstallationRequest {
    boolean enabled();

    @Nullable
    String publicKey();

    @Nullable
    String nonce();

    @Nullable
    String signature();

    @Nullable
    String bodyDigest();
}
