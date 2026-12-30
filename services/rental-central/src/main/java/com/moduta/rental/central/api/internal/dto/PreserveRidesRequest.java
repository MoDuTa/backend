package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.rental.central.api.NumberPattern;
import com.moduta.rental.central.domain.history.EndReason;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-52 철거 전 상세 보존 요청. 한 묶음은 500건(안)까지다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PreserveRidesRequest {

    @NotNull
    @PositiveOrZero
    private @Nullable Long endAppliedNo;

    @NotNull
    @Size(min = 1, max = 500)
    private @Nullable List<@NotNull @Valid Ride> rides;

    @AssertTrue
    boolean isRideIdUnique() {
        return isUnique(rides, Ride::getRideId);
    }

    /** 빠진 값은 각 필드의 검증이 거절한다. */
    private static <T> boolean isUnique(@Nullable List<T> items, Function<T, @Nullable Object> key) {
        if (items == null) {
            return true;
        }
        List<Object> keys = items.stream()
                .filter(Objects::nonNull)
                .map(key)
                .filter(Objects::nonNull)
                .toList();
        return keys.stream().distinct().count() == keys.size();
    }

    /** 대여나 이관 대여 한 건. 반납 예정 시각이 없으면 이관 대여다. */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Ride {

        @NotNull
        @Pattern(regexp = NumberPattern.RENT_REQUEST_ID)
        private @Nullable String rideId;

        @Pattern(regexp = NumberPattern.USER_ID)
        private @Nullable String userId;

        @NotBlank
        @Size(max = 10)
        private @Nullable String bikeNo;

        @NotNull
        private @Nullable OffsetDateTime startedAt;

        private @Nullable OffsetDateTime dueAt;

        @NotNull
        private @Nullable OffsetDateTime endedAt;

        @NotBlank
        @Size(max = 40)
        private @Nullable String rentStationId;

        @Size(max = 40)
        private @Nullable String returnStationId;

        /** station이 가진 이름 그대로다. 길이를 제한하지 않는다(D-RNT-167). */
        private @Nullable String rentStationName;

        private @Nullable String returnStationName;

        @NotNull
        private @Nullable EndReason endReason;

        @JsonProperty("isLateReturn")
        private @Nullable Boolean lateReturn;

        @NotNull
        @PositiveOrZero
        private @Nullable Integer feeRevision;

        @PositiveOrZero
        private @Nullable Integer feeAmount;

        @Pattern(regexp = "KRW")
        private @Nullable String legacyFeeUnit;

        @NotNull
        private @Nullable List<@NotNull @Valid Fee> fees;

        @NotNull
        private @Nullable List<@NotNull @Valid Report> reports;

        @NotNull
        private @Nullable OffsetDateTime retainUntil;

        @AssertTrue
        boolean isTimeOrdered() {
            return startedAt == null
                    || ((endedAt == null || !endedAt.isBefore(startedAt))
                            && (dueAt == null || dueAt.isAfter(startedAt)));
        }

        /** 이관 대여에는 늦은 반납 표시, 확정 차수, 정정 이력, 신고가 없고 기존 요금이 있으면 단위도 있다. */
        @AssertTrue
        boolean isFieldsMatchingKind() {
            if (dueAt != null) {
                return lateReturn != null
                        && legacyFeeUnit == null
                        && (feeRevision == null || feeRevision == 0 || feeAmount != null);
            }
            return lateReturn == null
                    && (feeRevision == null || feeRevision == 0)
                    && (feeAmount == null) == (legacyFeeUnit == null)
                    && (fees == null || fees.isEmpty())
                    && (reports == null || reports.isEmpty());
        }

        @AssertTrue
        boolean isDetailUnique() {
            return isUnique(fees, Fee::getRevision) && isUnique(reports, Report::getReportId);
        }
    }

    /** 차수별 확정 요금 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Fee {

        @NotNull
        @Positive
        private @Nullable Integer revision;

        @NotNull
        @PositiveOrZero
        private @Nullable Integer amount;

        @NotNull
        private @Nullable EndReason endReason;

        @NotNull
        private @Nullable OffsetDateTime endedAt;

        @Size(max = 30)
        private @Nullable String correctionCause;

        @NotNull
        private @Nullable OffsetDateTime confirmedAt;

        @Size(max = 10)
        private @Nullable String billingResult;
    }

    /** 이용자 신고와 처리 결과 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Report {

        @NotBlank
        @Size(max = 40)
        private @Nullable String reportId;

        @NotNull
        @Pattern(regexp = "UNLOCK_FAIL|RETURN_FAIL")
        private @Nullable String reportType;

        @NotNull
        private @Nullable OffsetDateTime reportedAt;

        @NotNull
        @Pattern(regexp = "RECEIVED|FIXED|CLOSED")
        private @Nullable String status;

        @Size(max = 20)
        private @Nullable String resolution;

        private @Nullable OffsetDateTime resolvedAt;
    }
}
