package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.BIK_TENANT_UNAVAILABLE;
import static com.moduta.common.tenant.TenantStatus.ENDED;
import static com.moduta.common.tenant.TenantStatus.PAUSED;
import static com.moduta.common.tenant.TenantStatusChange.Type.*;

import com.moduta.bike.domain.copy.TenantUpdate;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-BIK-01·10 등록 판정과 실제 적용·예약을 별도로 검증한다. */
@Component
public class TenantStatusInput {
    private static final long MAX_NUMBER = 9_007_199_254_740_991L;

    public record Source(TenantUpdate update, boolean registrationAllowed) {}

    public Source source(JsonNode data, String region) {
        try {
            require(region.equals(text(data.path("tenantId"))));
            var reservation = reservation(data.get("reservation"));
            var status = TenantStatus.valueOf(text(data.path("operationStatus")));
            long applied = number(data.path("appliedNo"));
            long latest = number(data.path("latestChangeNo"));
            require(latest >= applied && (reservation == null || reservation.reservationNo() <= latest));
            Instant checkedAt = time(data.path("checkedAt"));
            boolean dueEnd = reservation != null && reservation.targetStatus() == ENDED && reservation.isDue(checkedAt);
            boolean sourceAllowed = registrationAllowed(data.path("flags"));
            boolean statusAllowed = eligible(status);
            require(sourceAllowed == (statusAllowed && !dueEnd));
            var actual =
                    new AppliedTenantStatus<>(applied, status, storedTime(time(data.path("appliedAt"))), statusAllowed);
            Instant end = endTime(data, status);
            require(status != ENDED || reservation == null);
            return new Source(
                    new TenantUpdate(
                            new TenantStatusChange<>(APPLY, latest, actual, storedReservation(reservation)),
                            null,
                            null,
                            end,
                            true),
                    sourceAllowed);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        }
    }

    public TenantUpdate event(JsonNode data, String region) {
        require(region.equals(text(data.path("tenantId"))));
        var type = TenantStatusChange.Type.valueOf(text(data.path("changeType")));
        long seq = number(data.path("changeNo"));
        long applied = number(data.path("appliedNo"));
        TenantStatus status = TenantStatus.valueOf(text(data.path("operationStatus")));
        boolean flags = registrationAllowed(data.path("flags"));
        var reservation = reservation(data.get("reservation"));
        Long previous = optionalNumber(data.get("previousAppliedNo"));
        Long closed = optionalNumber(data.get("closedReservationNo"));
        require(seq >= applied && flags == eligible(status));
        if (type == APPLY) {
            require(seq == applied && previous != null && previous < applied);
        } else {
            require(seq > applied && previous == null && status != ENDED);
        }
        if (type == SCHEDULE || type == REPLACE) require(reservation != null && reservation.reservationNo() == seq);
        if (closed != null)
            require(closed < seq && (reservation == null || !closed.equals(reservation.reservationNo())));
        require(status != ENDED || reservation == null);
        return new TenantUpdate(
                new TenantStatusChange<>(
                        type,
                        seq,
                        new AppliedTenantStatus<>(applied, status, storedTime(time(data.path("appliedAt"))), flags),
                        storedReservation(reservation)),
                previous,
                closed,
                endTime(data, status),
                false);
    }

    // JDBC의 timestamptz 왕복과 같은 마이크로초 반올림. 원본의 기한 판정은 반올림 전에 끝낸다.
    private static Instant storedTime(Instant value) {
        return value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private static @Nullable TenantReservation<Boolean> storedReservation(@Nullable TenantReservation<Boolean> value) {
        if (value == null) return null;
        return new TenantReservation<>(
                value.reservationNo(), value.targetStatus(), storedTime(value.effectiveAt()), value.flags());
    }

    private static @Nullable TenantReservation<Boolean> reservation(@Nullable JsonNode node) {
        if (node == null || node.isNull()) return null;
        var status = TenantStatus.valueOf(text(node.path("targetStatus")));
        boolean flags = registrationAllowed(node.path("flags"));
        require((status == PAUSED || status == ENDED) && flags == eligible(status));
        return new TenantReservation<>(
                number(node.path("reservationNo")), status, time(node.path("effectiveAt")), flags);
    }

    private static @Nullable Instant endTime(JsonNode d, TenantStatus status) {
        var endedAt = optionalTime(d.get("endedAt"));
        var type = d.get("terminationType");
        if (status == ENDED) {
            require(endedAt != null
                    && type != null
                    && ("NORMAL".equals(type.asString("")) || "CANCEL_REGISTRATION".equals(type.asString(""))));
        } else {
            require(endedAt == null && (type == null || type.isNull()));
        }
        return endedAt;
    }

    private static boolean eligible(TenantStatus status) {
        return status == TenantStatus.READY || status == TenantStatus.ACTIVE || status == PAUSED;
    }

    private static boolean registrationAllowed(JsonNode flags) {
        JsonNode value = flags.path("isAssetRegistrationAllowed");
        require(value.isBoolean());
        return value.asBoolean();
    }

    private static String text(JsonNode node) {
        require(node.isString() && !node.asString().isBlank());
        return node.asString();
    }

    private static Instant time(JsonNode node) {
        return Instant.parse(text(node));
    }

    private static @Nullable Instant optionalTime(@Nullable JsonNode node) {
        return node == null || node.isNull() ? null : time(node);
    }

    private static long number(JsonNode node) {
        require(node.isIntegralNumber() && node.canConvertToLong() && node.asLong() > 0 && node.asLong() <= MAX_NUMBER);
        return node.asLong();
    }

    private static @Nullable Long optionalNumber(@Nullable JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isIntegralNumber() && node.canConvertToLong() && node.asLong() == 0) return 0L;
        return number(node);
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("지자체 상태 필수값 또는 판정이 올바르지 않습니다.");
    }
}
