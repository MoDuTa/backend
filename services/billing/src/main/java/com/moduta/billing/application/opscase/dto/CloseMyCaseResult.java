package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;

/** F-BIL-21 수동 확인 종료. 닫은 시각. */
public record CloseMyCaseResult(String caseId, OffsetDateTime closedAt) {}
