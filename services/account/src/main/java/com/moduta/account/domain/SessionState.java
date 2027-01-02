package com.moduta.account.domain;

import static com.moduta.account.domain.AccountError.*;

import java.time.Instant;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-ACC-03 로그인, F-ACC-20 세션·계정 상태 확인에서 같은 우선순위로 제한을 판정한다. */
@Builder
public record SessionState(
        String accountId,
        String roleCode,
        @Nullable String tenantId,
        String status,
        @Nullable String stopReason,
        boolean changeRequired,
        @Nullable Instant temporaryExpiresAt,
        boolean ready,
        Versions versions,
        Login login) {
    @Builder
    public record Versions(long credential, long state, long session, long recordNo) {}

    public record Login(
            @Nullable String id,
            @Nullable Instant expiresAt,
            @Nullable Long stateVersion) {}

    public long credentialVersion() {
        return versions.credential();
    }

    public long stateVersion() {
        return versions.state();
    }

    public long sessionVersion() {
        return versions.session();
    }

    public long recordNo() {
        return versions.recordNo();
    }

    public @Nullable String sessionId() {
        return login.id();
    }

    public void requireLoginStatus() {
        if (status.equals("STOPPING")) throw ACC_DRIVER_STOP_IN_PROGRESS.failure();
        if (status.equals("STOPPED"))
            throw ("TERMINATED".equals(stopReason) ? ACC_TENANT_TERMINATED : ACC_ACCOUNT_STOPPED).failure();
        if (!status.equals("ACTIVE")) throw ACC_SESSION_NOT_ISSUED.failure();
    }

    public void requireLogin(Instant now) {
        requireLoginStatus();
        if (changeRequired && (temporaryExpiresAt == null || !now.isBefore(temporaryExpiresAt)))
            throw ACC_TEMP_PASSWORD_EXPIRED.failure();
    }

    public boolean logoutOnly() {
        return status.equals("STOPPING") && changeRequired;
    }

    public String type() {
        if (status.equals("WITHDRAWING") || status.equals("STOPPING")) return "PROCESSING_RESTRICTED";
        if (changeRequired) return "FIRST_CHANGE_RESTRICTED";
        if (roleCode.equals("TENANT_MASTER") && !ready) return "READY_CHECK_PENDING";
        return "NORMAL";
    }

    public Snapshot check(String requestedId, long version, Instant now) {
        if (!status.equals("ACTIVE") && !status.equals("STOPPING") && !status.equals("WITHDRAWING"))
            return blocked(accountId, "ACCOUNT_NOT_USABLE");
        long sessionVersion = sessionVersion();
        String sessionId = login.id();
        Instant absoluteExpiresAt = login.expiresAt();
        if (version < sessionVersion) return blocked(accountId, "SESSION_VERSION_OLD");
        if (!requestedId.equals(sessionId) || version != sessionVersion || absoluteExpiresAt == null)
            return blocked(accountId, "SESSION_MISMATCH");
        if (!now.isBefore(absoluteExpiresAt)) return blocked(accountId, "SESSION_EXPIRED");
        return Snapshot.builder()
                .result("VALID")
                .accountId(accountId)
                .roleCode(roleCode)
                .tenantId(tenantId)
                .accountStatus(status)
                .sessionId(sessionId)
                .sessionVersion(sessionVersion)
                .sessionType(type())
                .isLogoutOnly(logoutOnly())
                .sessionAbsoluteExpiresAt(absoluteExpiresAt)
                .loginStateVersion(login.stateVersion())
                .recordNo(recordNo())
                .build();
    }

    public static Snapshot blocked(String id, String reason) {
        return Snapshot.builder()
                .accountId(id)
                .result("BLOCKED")
                .blockReason(reason)
                .build();
    }

    public Snapshot current(Instant now) {
        var result = check(login.id() == null ? "" : login.id(), sessionVersion(), now);
        if (result.recordNo() != null) return result;
        return Snapshot.builder()
                .accountId(accountId)
                .result("BLOCKED")
                .blockReason(result.blockReason())
                .recordNo(recordNo())
                .build();
    }

    @Builder
    public record Snapshot(
            String result,
            @Nullable String blockReason,
            String accountId,
            @Nullable String roleCode,
            @Nullable String tenantId,
            @Nullable String accountStatus,
            @Nullable String sessionId,
            @Nullable Long sessionVersion,
            @Nullable String sessionType,
            @Nullable Boolean isLogoutOnly,
            @Nullable Instant sessionAbsoluteExpiresAt,
            @Nullable Long loginStateVersion,
            @Nullable Long recordNo) {}
}
