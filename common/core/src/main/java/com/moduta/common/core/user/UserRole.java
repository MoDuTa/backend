package com.moduta.common.core.user;

/** Gateway가 {@code X-User-Role}로 넘기는 역할. 원본은 Account ERD의 {@code role_code}다. */
public enum UserRole {
    CITIZEN,
    ROOT,
    CENTRAL_MASTER,
    CENTRAL_GENERAL,
    TENANT_MASTER,
    TENANT_GENERAL,
    DRIVER,
    BILLING_OPERATOR,
    ACCOUNT_OPERATOR
}
