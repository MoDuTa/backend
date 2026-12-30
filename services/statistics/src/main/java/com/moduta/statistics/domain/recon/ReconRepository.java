package com.moduta.statistics.domain.recon;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-STT-04 일일 대조 이력(`recon_run`), 재대조 대상(`recon_pending`), 대조 마감(`recon_scope`) 저장소. */
public interface ReconRepository {

    String SOURCE_RENTAL = "RENTAL";
    String KIND_RENTAL = "RENTAL";
    String KIND_RESEND_LIST = "RESEND_LIST";
    String KIND_UNUSED_LIST = "UNUSED_LIST";

    String SCOPE_ACTIVE = "ACTIVE";
    String SCOPE_COMPLETED = "COMPLETED";
    String SCOPE_NO_RESPONSE = "NO_RESPONSE";

    String TRIGGER_DAILY = "DAILY";
    String TRIGGER_RETRY = "RETRY";
    String TRIGGER_CORRECTION_RESEND = "CORRECTION_RESEND";
    String TRIGGER_UNUSED_CORRECTION = "UNUSED_CORRECTION";
    String TRIGGER_LATE_EVENT = "LATE_EVENT";

    String FAIL_NO_RESPONSE = "NO_RESPONSE";
    String FAIL_PARTIAL_LIST = "PARTIAL_LIST";
    String FAIL_COUNT_MISMATCH = "COUNT_MISMATCH";

    List<String> findEligibleScopeTenantIds();

    void ensureScopeExists(String tenantId, String sourceService);

    int reopenCompletedScopesWithPending(String sourceService);

    List<ReconScopeRow> findActiveScopes(String sourceService);

    Optional<ReconScopeRow> findScope(String tenantId, String sourceService);

    List<ReconScopeRow> findScopesByTenant(String tenantId);

    void recordClosingDate(String tenantId, String sourceService, LocalDate closingDate);

    void recordResponse(String tenantId, String sourceService, LocalDate batchDate, @Nullable LocalDate doneDate);

    int recordNoResponse(String tenantId, String sourceService, LocalDate batchDate);

    int completeScopeIfReady(String tenantId, String sourceService, Instant now);

    int markScopeNoResponseIfExceeded(String tenantId, String sourceService, int threshold, Instant now);

    List<ReconPendingRow> findPending(String tenantId, String reconKind);

    int countPendingByTenant(String tenantId);

    void insertPendingIfAbsent(
            String tenantId, String reconKind, LocalDate targetDate, String pendingReason, Instant requestedAt);

    void upsertCorrectionPending(
            String tenantId, String reconKind, LocalDate targetDate, String pendingReason, Instant requestedAt);

    void deletePending(String tenantId, String reconKind, LocalDate targetDate);

    void deleteAllPendingForTenant(String tenantId);

    boolean existsBatchRun(String tenantId, String reconKind, LocalDate targetDate, LocalDate batchDate);

    Optional<LocalDate> findMaxTargetDate(String tenantId, String reconKind);

    int expireStaleRebuildHold(String tenantId, LocalDate targetDate, Instant now);

    int insertDoneRunIfAbsent(
            String tenantId,
            String reconKind,
            LocalDate targetDate,
            LocalDate batchDate,
            String triggerReason,
            int sourceCount,
            int beforeCount,
            int afterCount,
            boolean adjusted,
            Instant finishedAt);

    int insertFailedRunIfAbsent(
            String tenantId,
            String reconKind,
            LocalDate targetDate,
            LocalDate batchDate,
            String triggerReason,
            @Nullable Integer sourceCount,
            @Nullable Integer beforeCount,
            String failReason,
            Instant finishedAt);

    Optional<Long> tryStartRebuildHold(
            String tenantId, LocalDate targetDate, LocalDate batchDate, String triggerReason, Instant holdExpiresAt);

    int completeRebuildRun(
            long reconId, int sourceCount, int beforeCount, int afterCount, boolean adjusted, Instant finishedAt);

    int failRebuildRun(
            long reconId,
            @Nullable Integer sourceCount,
            @Nullable Integer beforeCount,
            String failReason,
            Instant finishedAt);

    int purgeExpiredReconRuns(LocalDate cutoffBatchDate);

    record ReconScopeRow(
            String tenantId,
            String sourceService,
            String scopeStatus,
            @Nullable LocalDate closingDate,
            @Nullable LocalDate lastDoneDate,
            @Nullable LocalDate lastBatchDate,
            int failStreak,
            @Nullable Instant closedAt) {}

    record ReconPendingRow(String tenantId, String reconKind, LocalDate targetDate, String pendingReason) {}
}
