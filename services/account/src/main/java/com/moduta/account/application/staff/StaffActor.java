package com.moduta.account.application.staff;

import org.jspecify.annotations.Nullable;

/** F-ACC-11~16 관리자·배송기사 계정 관리 요청자. */
public record StaffActor(String id, String role, @Nullable String tenantId, String sessionId, long sessionVersion) {}
