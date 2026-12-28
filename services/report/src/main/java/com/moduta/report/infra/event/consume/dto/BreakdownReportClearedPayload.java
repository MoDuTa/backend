package com.moduta.report.infra.event.consume.dto;

import java.time.OffsetDateTime;

/** EV-BIK-03 고장 신고 사유 해제 페이로드. */
public record BreakdownReportClearedPayload(String bikeNo, OffsetDateTime submittedAt) {}
