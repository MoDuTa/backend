package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import java.util.List;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회. 목록과 상세에 같은 대상 조건을 사용한다. */
public enum StaffScope {
    LOCAL,
    DRIVERS,
    CENTRAL,
    OPERATORS;

    void verify(StaffAccess access, StaffActor actor) {
        switch (this) {
            case LOCAL -> access.require(actor, "TENANT_MASTER", "TENANT_GENERAL");
            case DRIVERS -> access.require(actor, "TENANT_MASTER");
            case CENTRAL -> access.require(actor, "CENTRAL_MASTER", "CENTRAL_GENERAL");
            case OPERATORS -> access.require(actor, "ROOT");
        }
    }

    List<String> targets(StaffActor actor) {
        return switch (this) {
            case LOCAL ->
                actor.role().equals("TENANT_MASTER")
                        ? List.of("TENANT_MASTER", "TENANT_GENERAL")
                        : List.of("TENANT_MASTER");
            case DRIVERS -> List.of("DRIVER");
            case CENTRAL ->
                actor.role().equals("CENTRAL_MASTER")
                        ? List.of("CENTRAL_GENERAL", "TENANT_MASTER", "BILLING_OPERATOR")
                        : List.of("TENANT_MASTER");
            case OPERATORS -> List.of("ACCOUNT_OPERATOR");
        };
    }

    static void tenantId(String tenantId) {
        if (!tenantId.matches("(?!000)[0-9]{3}")) throw ACC_INVALID_REQUEST.failure();
    }
}
