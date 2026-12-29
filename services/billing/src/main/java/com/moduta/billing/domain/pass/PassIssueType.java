package com.moduta.billing.domain.pass;

/** 이용권을 발급한 경로(ERD 3.4) */
public enum PassIssueType {
    /** 구매. 무료 이용권도 포함한다 */
    PURCHASE,
    SUCCESSION
}
