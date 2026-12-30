package com.moduta.rental.regional.application.anomaly.dto;

import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import java.time.OffsetDateTime;

/** 닫은 이상 건 */
public record CloseAnomalyResult(String anomalyId, ExceptionStatus status, String closedBy, OffsetDateTime closedAt) {}
