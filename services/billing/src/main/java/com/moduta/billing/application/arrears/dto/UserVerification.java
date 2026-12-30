package com.moduta.billing.application.arrears.dto;

import java.time.OffsetDateTime;

/**
 * 이용자 확인값. 화면이 이용자 표시 정보를 받을 때 account에 그대로 넘긴다.
 *
 * @param expiresAt 만료 시각
 */
public record UserVerification(String token, OffsetDateTime expiresAt) {}
