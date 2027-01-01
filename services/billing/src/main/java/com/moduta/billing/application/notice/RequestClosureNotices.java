package com.moduta.billing.application.notice;

import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.notice.ClosureNoticeJob;
import com.moduta.billing.domain.notice.ClosureNoticeJobRepository;
import com.moduta.billing.domain.notice.ClosureNoticeSentRepository;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.TenantPassHolder;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(2·3단계, E2). 저장해 둔 알림 작업마다 이용권 보유자를 회원 번호 순서로 나눠 찾아
 * 한 번씩 알린다.
 *
 * <p>묶음마다 트랜잭션을 나눠, 멈추거나 실패하면 마지막으로 처리한 회원 다음부터 이어서 한다. 회원마다 보낸 기록을 새로 넣은 쪽만 알리므로 두 pod가 함께 돌아도 한
 * 번이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequestClosureNotices {

    static final int BATCH_SIZE = 1_000;

    /** 이 시간이 지나면 새 묶음을 시작하지 않는다. 마지막 묶음도 잠금 54초 안에 끝난다 */
    private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

    private final ClosureNoticeJobRepository jobs;
    private final ClosureNoticeSentRepository sent;
    private final TenantSnapshotRepository snapshots;
    private final PassRepository passes;
    private final ClosureAlertRequester alerts;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 보유자가 많은 지자체가 나머지를 막지 않게 작업마다 한 묶음씩 번갈아 한다. */
    public void execute() {
        OffsetDateTime endsAt = now().plus(TIME_LIMIT);
        Deque<ClosureNoticeJob> waiting = new ArrayDeque<>(jobs.findRunning());
        while (!waiting.isEmpty()) {
            if (!now().isBefore(endsAt)) {
                log.info("시간이 다 되어 운영 중지·종료 알림 작업 {}건을 다음 회차에 이어서 합니다", waiting.size());
                return;
            }
            requestNextKeepingOnFailure(waiting.remove()).ifPresent(waiting::add);
        }
    }

    /** 한 작업이 실패해도 나머지를 계속한다. */
    private Optional<ClosureNoticeJob> requestNextKeepingOnFailure(ClosureNoticeJob job) {
        LogContext.businessId("%s:%d".formatted(job.tenantId(), job.appliedNo()));
        try {
            return transaction.execute(status -> requestNext(job));
        } catch (RuntimeException e) {
            log.warn("운영 중지·종료 알림의 한 묶음을 요청하지 못해 다음 회차에 이어서 합니다. {} {}", job.tenantId(), job.appliedNo(), e);
            return Optional.empty();
        }
    }

    /**
     * 한 묶음을 처리한다. 커밋할 때까지 지자체의 다음 상태가 적용되지 못하게 잡는다.
     *
     * @return 남은 회원이 있으면 이어서 할 작업. 끝났거나 다른 쪽이 먼저 맡았으면 비어 있다
     */
    private Optional<ClosureNoticeJob> requestNext(ClosureNoticeJob job) {
        TenantSnapshot tenant = snapshots.findForShare(job.tenantId()).orElseThrow();
        @Nullable AppliedTenantStatus<Boolean> stopped = tenant.findStopped();
        OffsetDateTime now = now();
        if (stopped == null || stopped.appliedNo() != job.appliedNo()) {
            // E2. 새 상태도 운영 중지·종료이면 그 적용 번호의 작업이 따로 있다
            jobs.stopIfRunning(job, now);
            return Optional.empty();
        }
        if (!now.isBefore(job.createdAt().plus(ClosureAlertRequester.validityOf(stopped)))) {
            // E2. 받는 쪽도 이때부터는 알림함에조차 저장하지 않는다
            log.error("기한이 지나 남은 보유자에게 알리지 않고 작업을 끝냅니다. {} {}", job.tenantId(), job.appliedNo());
            jobs.stopIfRunning(job, now);
            return Optional.empty();
        }
        List<TenantPassHolder> holders = passes.findHolders(job.tenantId(), job.lastUserId(), now, BATCH_SIZE);
        ClosureNoticeJob next =
                holders.isEmpty() ? job : job.advancedTo(holders.getLast().userId());
        boolean isLast = holders.size() < BATCH_SIZE;
        if (jobs.advanceIfUnchanged(job, next, isLast ? now : null) == 0) {
            return Optional.empty();
        }
        alertOnce(job, tenant, stopped, holders);
        return isLast ? Optional.empty() : Optional.of(next);
    }

    private void alertOnce(
            ClosureNoticeJob job,
            TenantSnapshot tenant,
            AppliedTenantStatus<Boolean> stopped,
            List<TenantPassHolder> holders) {
        List<String> userIds = holders.stream().map(TenantPassHolder::userId).toList();
        Set<String> added = new HashSet<>(sent.insertHoldersIfAbsent(job.tenantId(), job.appliedNo(), userIds));
        holders.stream()
                .filter(holder -> added.contains(holder.userId()))
                .forEach(holder -> alerts.request(tenant, stopped, holder.userId(), holder.passId(), job.createdAt()));
    }

    /** 지자체 사본을 기다린 뒤에 다시 읽는다. */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
