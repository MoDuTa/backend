package com.moduta.simulator.application.device.dto;

import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-01 단말 키 적재 A1. 지자체 하나의 단말 공통 설정 전체. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReplaceServerKeysCommand {
    private final String operatorId;
    private final String tenantId;
    /** 키 ID별 서명 공개키(Base64) */
    private final Map<String, String> signKeys;

    private final String sealPublicKey;
}
