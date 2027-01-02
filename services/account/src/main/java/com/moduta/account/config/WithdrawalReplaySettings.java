package com.moduta.account.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** F-ACC-26 시민 탈퇴 결과 재확인. 원본 보존과 수신처 대조가 합의될 때까지 둘 다 끈다. */
@ConfigurationProperties("moduta.account.withdrawal-replay")
public record WithdrawalReplaySettings(boolean captureEnabled, boolean dispatchEnabled) {}
