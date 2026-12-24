package com.moduta.simulator.domain.serverkey;

import java.util.List;

/** 지자체 하나에 저장된 서버 공개키의 요약. 키 값은 담지 않는다. */
public record ServerKeyStatus(String tenantId, List<String> signKeyIds, boolean hasSealKey) {}
