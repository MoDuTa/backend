package com.moduta.billing.application.port;

import com.moduta.billing.domain.copy.PolicySnapshot;
import java.util.Map;
import java.util.Optional;

/** 이용권 상품의 원본(policy). 응답하지 않거나 계약과 다르게 답하면 예외를 던진다. */
public interface PolicyPort {

    /** 정책 이력이 있는 모든 지자체의 마지막 변경 순서(API-POL-18) */
    Map<String, Long> listLastChangeNos();

    /** 한 지자체의 시행 중·시행 예정 버전 전체(API-POL-19). 정책 이력이 없는 지자체면 비어 있다. */
    Optional<PolicySnapshot> findSnapshot(String tenantId);
}
