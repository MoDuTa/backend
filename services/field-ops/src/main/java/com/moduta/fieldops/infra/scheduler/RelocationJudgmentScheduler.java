package com.moduta.fieldops.infra.scheduler;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.plan.RunCenterJudgment;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentRequest;
import com.moduta.fieldops.application.status.RefreshFieldStatus;
import com.moduta.fieldops.application.status.RefreshFieldStatus.RefreshResult;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-FOP-09 10분 마감 보완(DEADLINE) 및 수시 재계산(RECALC) 스케줄러. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RelocationJudgmentScheduler {
    private static final Logger log = LoggerFactory.getLogger(RelocationJudgmentScheduler.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;
    private final RefreshFieldStatus refreshFieldStatus;
    private final RunCenterJudgment runCenterJudgment;

    private record RecalcTarget(String centerId, long recalcRequestedSeq) {}

    /**
     * 매 10분 경계 + 2분(02, 12, 22, 32, 42, 52분)에 아직 판단을 시작하지 않은 센터를 보완 실행한다(F-FOP-09 흐름 1·E5·E6).
     * 현장 현황(API-RNT-39·API-RPT-13)은 지역 전체 1회만 갱신한 뒤 미실행 센터별 판단을 수행한다.
     */
    @Scheduled(cron = "${moduta.field-ops.deadline-cron:0 2,12,22,32,42,52 * * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-FOP-09:deadline", lockAtLeastFor = "30s", lockAtMostFor = "8m")
    public void runDeadlineFallback() {
        String tenantStatus = jdbc.sql("select current_status from tenant_snapshot where singleton_id = 1")
                .query(String.class)
                .optional()
                .orElse(null);
        if (tenantStatus != null && !"ACTIVE".equals(tenantStatus)) {
            return;
        }
        OffsetDateTime roundAt = RunCenterJudgment.truncateTo10Min(dbTime.now().atOffset(KST));
        List<String> pendingCenters = jdbc.sql("""
                select c.center_id
                  from center_copy c
                 where c.use_status = 'ENABLED'
                   and not exists (
                       select 1 from judgment_round jr
                        where jr.center_id = c.center_id
                          and jr.round_at = :roundAt
                   )
                 order by c.center_id
                """)
                .param("roundAt", roundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .query(String.class)
                .list();
        if (pendingCenters.isEmpty()) {
            return;
        }

        RefreshResult refreshed = refreshFieldStatus.execute();
        if (!refreshed.succeeded()) {
            String failReason = refreshed.failReason() != null ? refreshed.failReason() : "RENTAL_FAILED";
            log.warn("10분 마감 보완 현장 현황 조회 실패로 회차 실패 기록 roundAt={} reason={}", roundAt, failReason);
            OffsetDateTime now = dbTime.now().atOffset(KST);
            for (String centerId : pendingCenters) {
                jdbc.sql("""
                        insert into judgment_round(
                            center_id, round_at, trigger_type, result, reason, started_at, finished_at
                        ) values (
                            :centerId, :roundAt, 'DEADLINE', 'FAILED', :reason, :now, :now
                        )
                        on conflict (center_id, round_at) do nothing
                        """)
                        .param("centerId", centerId)
                        .param("roundAt", roundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("reason", failReason)
                        .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                        .update();
            }
            return;
        }

        for (String centerId : pendingCenters) {
            try {
                runCenterJudgment.execute(JudgmentRequest.forDeadline(centerId, roundAt));
            } catch (RuntimeException ex) {
                log.warn("10분 마감 보완 판단 실패 centerId={} roundAt={}: {}", centerId, roundAt, ex.getMessage());
            }
        }
    }

    /** 수시 재계산 요청(`recalc_requested_seq > recalc_done_seq`)이 있는 센터를 부분 재계산한다(T08 3.1절). */
    @Scheduled(fixedDelayString = "${moduta.field-ops.recalc-delay-ms:10000}")
    @SchedulerLock(name = "F-FOP-09:recalc", lockAtLeastFor = "5s", lockAtMostFor = "2m")
    public void runPendingRecalcs() {
        List<RecalcTarget> targets = jdbc.sql("""
                select cs.center_id, cs.recalc_requested_seq
                  from center_state cs
                  join center_copy c on c.center_id = cs.center_id
                 where c.use_status = 'ENABLED'
                   and cs.recalc_requested_seq > cs.recalc_done_seq
                 order by cs.center_id
                """).query(RecalcTarget.class).list();

        for (RecalcTarget target : targets) {
            try {
                runCenterJudgment.execute(JudgmentRequest.forRecalc(target.centerId(), target.recalcRequestedSeq()));
            } catch (RuntimeException ex) {
                log.warn(
                        "수시 재계산 실패 centerId={} targetSeq={}: {}",
                        target.centerId(),
                        target.recalcRequestedSeq(),
                        ex.getMessage());
            }
        }
    }
}
