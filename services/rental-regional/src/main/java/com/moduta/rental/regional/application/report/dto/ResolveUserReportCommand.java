package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.report.Resolution;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 관리자가 report에서 정한 신고 처리 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ResolveUserReportCommand {

    private final String reportId;
    /** 결정 이력 번호 */
    private final String decisionId;

    private final Resolution resolution;
    /** 반납 보정이면 반드시 있다 */
    private final @Nullable String returnStationId;
    /** 관리자가 반납된 자전거를 현장에서 확인한 시각. 반납 보정일 때만 올 수 있다 */
    private final @Nullable OffsetDateTime checkedAt;
    /** 처리한 관리자 계정 번호 */
    private final String handlerId;
}
