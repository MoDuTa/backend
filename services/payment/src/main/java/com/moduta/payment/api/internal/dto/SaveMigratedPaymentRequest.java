package com.moduta.payment.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.payment.api.UuidV7;
import com.moduta.payment.domain.migration.TimePrecision;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/** API-PAY-15 기존 서비스 결제 저장 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SaveMigratedPaymentRequest implements TenantScopedRequest {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    @NotNull
    @Pattern(regexp = UuidV7.PATTERN)
    private @Nullable String reflectRequestId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String userId;

    @NotNull
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    @NotNull
    @Pattern(regexp = "[A-Z0-9_]{1,40}")
    private @Nullable String legacyOrgId;

    @NotNull
    @Pattern(regexp = "[A-Z0-9_]{1,40}")
    private @Nullable String sourceSystemId;

    @NotBlank
    @Size(max = 80)
    private @Nullable String legacyPaymentId;

    @Size(min = 1, max = 80)
    private @Nullable String sourcePassId;

    @NotBlank
    @Size(max = 100)
    private @Nullable String productName;

    @NotNull
    @Positive
    private @Nullable Integer amount;

    @NotNull
    @JsonDeserialize(using = IsoDateTimeDeserializer.class)
    private @Nullable OffsetDateTime closedAt;

    @NotNull
    private @Nullable TimePrecision closedAtPrecision;

    @NotBlank
    @Size(max = 40)
    private @Nullable String legacyMethod;

    @NotNull
    @Pattern(regexp = "[A-Z0-9_]{1,20}")
    private @Nullable String methodType;

    @JsonDeserialize(using = IsoDateTimeDeserializer.class)
    private @Nullable OffsetDateTime refundCompletedAt;

    private @Nullable TimePrecision refundCompletedAtPrecision;

    @Positive
    private @Nullable Integer refundAmount;

    /** 날짜까지만 있는 시각은 한국 시간 0시로 온다. */
    @AssertTrue
    public boolean isDateAtMidnight() {
        return isMidnightIfDate(closedAt, closedAtPrecision)
                && isMidnightIfDate(refundCompletedAt, refundCompletedAtPrecision);
    }

    /** 환불의 세 값은 함께 있거나 함께 없다. */
    @AssertTrue
    public boolean isRefundComplete() {
        return (refundCompletedAt == null) == (refundCompletedAtPrecision == null)
                && (refundCompletedAt == null) == (refundAmount == null);
    }

    @AssertTrue
    public boolean isRefundWithinAmount() {
        return amount == null || refundAmount == null || refundAmount <= amount;
    }

    /** 하나라도 날짜까지만 있으면 한국 날짜로 비교하고 같은 날은 받는다(D-PAY-29). */
    @AssertTrue
    public boolean isRefundNotBeforePayment() {
        if (closedAt == null || refundCompletedAt == null || !refundCompletedAt.isBefore(closedAt)) {
            return true;
        }
        boolean isDateOnly =
                closedAtPrecision == TimePrecision.DATE || refundCompletedAtPrecision == TimePrecision.DATE;
        return isDateOnly
                && !toKorea(refundCompletedAt)
                        .toLocalDate()
                        .isBefore(toKorea(closedAt).toLocalDate());
    }

    private static boolean isMidnightIfDate(@Nullable OffsetDateTime time, @Nullable TimePrecision precision) {
        return time == null
                || precision != TimePrecision.DATE
                || toKorea(time).toLocalTime().equals(LocalTime.MIDNIGHT);
    }

    private static ZonedDateTime toKorea(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA);
    }
}
