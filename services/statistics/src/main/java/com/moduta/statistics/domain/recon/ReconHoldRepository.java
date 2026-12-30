package com.moduta.statistics.domain.recon;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/** F-STT-03 E3 대조 재구성 보류(`recon_run`) 확인·만료 해제 및 재대조 대상(`recon_pending`) 등록 저장소. */
public interface ReconHoldRepository {

    Optional<RebuildHold> findActiveHold(String tenantId, String reconKind, LocalDate targetDate);

    int expireHoldIfPast(long reconId, Instant now);

    void insertPendingIfAbsent(
            String tenantId, String reconKind, LocalDate targetDate, String pendingReason, Instant requestedAt);

    boolean isScopeClosedForDate(String tenantId, LocalDate targetDate);

    record RebuildHold(long reconId, Instant holdExpiresAt) {}
}
