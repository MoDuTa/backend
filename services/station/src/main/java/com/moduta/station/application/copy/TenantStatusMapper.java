package com.moduta.station.application.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.copy.TenantSnapshot.Current;
import com.moduta.station.domain.copy.TenantSnapshot.Kind;
import com.moduta.station.domain.copy.TenantSnapshot.Reservation;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 불완전한 통지로 기존 사본을 비우지 않는다. */
final class TenantStatusMapper {
    private static final Set<String> STATUSES = Set.of("REGISTERED", "READY", "ACTIVE", "PAUSED", "ENDED");
    private static final Set<String> FLAGS = Set.of(
            "isSelectable",
            "isMapVisible",
            "isPurchaseAllowed",
            "isRentalAllowed",
            "isPolicySaveAllowed",
            "isAccountManageAllowed",
            "isAssetRegistrationAllowed");

    private TenantStatusMapper() {}

    static Change status(JsonNode data, boolean fromSource) {
        Kind kind = fromSource ? Kind.SOURCE : eventKind(data.path("changeType").asString(""));
        String status = data.path("operationStatus").asString("");
        long appliedNo = sequence(data.path("appliedNo"));
        long changeNo = sequence(data.path(fromSource ? "latestChangeNo" : "changeNo"));
        JsonNode endedAt = data.path("endedAt");
        if (!STATUSES.contains(status)
                || changeNo < appliedNo
                || (kind == Kind.APPLY && changeNo != appliedNo)
                || status.equals("ENDED") != present(endedAt)) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        Current current = new Current(
                status, flags(data), appliedNo, time(data.path("appliedAt")), present(endedAt) ? time(endedAt) : null);
        Reservation reservation = reservation(data.path("reservation"));
        JsonNode closed = data.path("closedReservationNo");
        if (kind == Kind.CANCEL && reservation != null) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        // 예약 적용 시 남은 예정은 없다. 수락·준비 전환에서만 기존 종료 예정이 유지될 수 있다.
        if (kind == Kind.APPLY
                && reservation != null
                && (present(closed)
                        || !("ACTIVE".equals(status) || "READY".equals(status))
                        || !"ENDED".equals(reservation.status()))) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        // API-TNT-29만 원본 조회 시각에 이미 도달한 종료 예약을 등록 판정에 반영한다.
        boolean registrationAllowed = current.permitsAssetRegistration();
        if (fromSource) {
            Instant checkedAt = time(data.path("checkedAt"));
            if (reservation != null
                    && "ENDED".equals(reservation.status())
                    && !checkedAt.isBefore(reservation.scheduledAt())) {
                registrationAllowed = false;
            }
        }
        if (current.flags().path("isAssetRegistrationAllowed").asBoolean() != registrationAllowed) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        if ((kind == Kind.SCHEDULE || kind == Kind.REPLACE)
                && (reservation == null || reservation.reservationNo() != changeNo)) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        Long previous = kind == Kind.APPLY ? sequence(data.path("previousAppliedNo")) : null;
        return new Change(current, changeNo, reservation, kind, previous, present(closed) ? sequence(closed) : null);
    }

    private static Kind eventKind(String value) {
        return switch (value) {
            case "SCHEDULE" -> Kind.SCHEDULE;
            case "REPLACE" -> Kind.REPLACE;
            case "CANCEL" -> Kind.CANCEL;
            case "APPLY" -> Kind.APPLY;
            default -> throw new BusinessException(STN_TENANT_UNAVAILABLE);
        };
    }

    private static @Nullable Reservation reservation(JsonNode node) {
        if (!present(node)) {
            return null;
        }
        String status = node.path("targetStatus").asString("");
        if (!status.equals("PAUSED") && !status.equals("ENDED")) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        return new Reservation(
                sequence(node.path("reservationNo")), status, flags(node), time(node.path("effectiveAt")));
    }

    static long sequence(JsonNode node) {
        if (!node.isIntegralNumber()
                || !node.canConvertToLong()
                || node.asLong() < 1
                || node.asLong() > 9_007_199_254_740_991L) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        return node.asLong();
    }

    private static JsonNode flags(JsonNode node) {
        JsonNode flags = node.path("flags");
        if (FLAGS.stream().anyMatch(key -> !flags.path(key).isBoolean())) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        return flags;
    }

    private static boolean present(JsonNode value) {
        return !value.isMissingNode() && !value.isNull();
    }

    private static Instant time(JsonNode node) {
        try {
            return Instant.parse(node.asString(""));
        } catch (DateTimeException e) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
    }
}
