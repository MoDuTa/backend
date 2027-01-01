package com.moduta.rental.regional.application.report.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 관리자가 현장을 확인한 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplySiteCheckCommand {

    /** 현장 확인 결과(API-RNT-33 {@code siteResult}) */
    public enum SiteResult {
        /** 미발견 */
        NOT_FOUND,
        /** 위치 정정 */
        RELOCATED
    }

    private final String bikeNo;
    private final String reportId;

    /** 결정 이력 번호 */
    private final String decisionId;

    private final SiteResult siteResult;

    /** 정정할 대여소. 위치 정정이면 반드시 있다 */
    private final @Nullable String stationId;

    /** 현장을 확인한 시각 */
    private final OffsetDateTime checkedAt;
}
