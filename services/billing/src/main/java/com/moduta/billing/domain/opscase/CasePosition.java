package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;

/** 건 목록을 이어 읽을 자리. 연 시각 순서다. */
public record CasePosition(OffsetDateTime openedAt, String caseId) {}
