package com.moduta.account.application.staff;

import com.moduta.account.infra.client.DriverLockClient;
import com.moduta.common.core.error.RemoteCallException;
import org.jspecify.annotations.Nullable;
import org.springframework.web.client.RestClientException;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. API-FOP-35의 거절 사유만 사용한다. */
record DriverLockResult(
        Kind kind, @Nullable String reason, @Nullable Integer loadCount) {
    enum Kind {
        LOCKED,
        REJECTED,
        MANUAL,
        UNKNOWN
    }

    private static final DriverLockResult UNKNOWN = new DriverLockResult(Kind.UNKNOWN, null, null);

    boolean decided() {
        return kind == Kind.LOCKED || kind == Kind.REJECTED;
    }

    static DriverLockResult call(DriverLockClient client, DriverStopCheck.Attempt a) {
        try {
            var response =
                    client.check(a.tenant(), a.driver(), a.id(), new DriverLockClient.Request(a.id(), "LOCK_CHECK"));
            var d = response == null ? null : response.data();
            if (d == null
                    || !a.id().equals(d.stopRequestId())
                    || !a.driver().equals(d.driverId())
                    || d.decidedAt() == null
                    || d.loadCount() == null
                    || d.loadCount() < 0
                    || d.activeSessionCount() == null
                    || d.activeSessionCount() < 0
                    || d.activeSessionCount() > 1) return UNKNOWN;
            if ("LOCKED".equals(d.result())
                    && d.rejectCode() == null
                    && d.loadCount() == 0
                    && d.activeSessionCount() == 0) return new DriverLockResult(Kind.LOCKED, null, null);
            if (!"REJECTED".equals(d.result()) || d.rejectCode() == null) return UNKNOWN;
            return switch (d.rejectCode()) {
                case "ON_DUTY", "OTHER_LOCK" -> new DriverLockResult(Kind.REJECTED, d.rejectCode(), null);
                case "LOADED" ->
                    d.loadCount() > 0 ? new DriverLockResult(Kind.REJECTED, d.rejectCode(), d.loadCount()) : UNKNOWN;
                default -> UNKNOWN;
            };
        } catch (RemoteCallException e) {
            if ((Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("FOP_DRIVER_NOT_FOUND"))
                    || (Integer.valueOf(409).equals(e.getStatus()) && e.hasCode("FOP_STOP_REQUEST_CONFLICT")))
                return new DriverLockResult(Kind.MANUAL, null, null);
            return UNKNOWN;
        } catch (RestClientException e) {
            return UNKNOWN;
        }
    }
}
