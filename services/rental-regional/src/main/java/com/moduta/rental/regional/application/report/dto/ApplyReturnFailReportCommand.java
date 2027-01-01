package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 시민의 반납 확인 실패 신고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyReturnFailReportCommand {

    private final String reportId;
    /** 신고한 이용자 */
    private final String reporterId;
    /** report가 신고를 저장한 시각 */
    private final OffsetDateTime reportedAt;

    private final String rentalId;
    /** 시민이 고른 잠근 대여소 */
    private final @Nullable String lockedStationId;

    private final Position position;
    /** 시민 앱이 단말에서 받아 둔 세션 종료 증거. 형식이 틀렸을 수 있다 */
    private final @Nullable SignedText sessionEndEvidence;

    private final @Nullable String content;
}
