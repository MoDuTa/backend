package com.moduta.rental.regional.application.report.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 대여자의 도난 신고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyTheftReportCommand {

    private final String reportId;
    private final String rentalId;
    /** 신고한 이용자 */
    private final String reporterId;
    /** report가 신고를 저장한 시각 */
    private final OffsetDateTime reportedAt;
}
