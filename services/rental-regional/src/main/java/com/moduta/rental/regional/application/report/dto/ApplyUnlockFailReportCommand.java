package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 시민의 잠금 해제 실패 신고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyUnlockFailReportCommand {

    /** 시도한 해제 경로(API-RNT-28 {@code unlockPath}) */
    public enum UnlockPath {
        /** 세션 키 */
        SESSION_KEY,
        /** 예비 경로 */
        BACKUP
    }

    private final String reportId;
    /** 신고한 이용자 */
    private final String reporterId;
    /** report가 신고를 저장한 시각 */
    private final OffsetDateTime reportedAt;

    private final TargetType targetType;
    /** 대상이 대여 요청이면 반드시 있다 */
    private final @Nullable String rentRequestId;
    /** 대상이 임시잠금이면 반드시 있다 */
    private final @Nullable String rentalId;
    /** 저장하지 않고 같은 번호로 다시 온 요청을 대조할 때만 쓴다 */
    private final @Nullable UnlockPath unlockPath;

    private final @Nullable String content;
    private final @Nullable Position position;

    /** 대상 종류에 맞는 번호. 다른 번호가 함께 와도 쓰지 않는다. API가 먼저 확인한다. */
    public String targetId() {
        return Objects.requireNonNull(targetType == TargetType.RENT_REQUEST ? rentRequestId : rentalId);
    }
}
