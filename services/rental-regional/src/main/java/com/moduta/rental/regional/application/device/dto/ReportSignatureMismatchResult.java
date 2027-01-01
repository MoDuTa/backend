package com.moduta.rental.regional.application.device.dto;

import com.moduta.rental.regional.domain.device.RecheckResult;

/**
 * 서명 불일치 보고를 받은 결과.
 *
 * @param isCounted 집계에 셌는지
 */
public record ReportSignatureMismatchResult(long reportId, RecheckResult recheckResult, boolean isCounted) {}
