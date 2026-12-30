package com.moduta.statistics.application.aggregate;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import com.moduta.statistics.config.StatisticsProperties;
import com.moduta.statistics.domain.recon.ReconHoldRepository;
import com.moduta.statistics.domain.recon.ReconHoldRepository.RebuildHold;
import com.moduta.statistics.domain.usage.AnonKeyHasher;
import com.moduta.statistics.domain.usage.UsageAggregateRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-STT-03 통계 사전 집계 반영 (1단계: EV-RNT-03 대여 종료).
 *
 * <p>정정 표시(`isCorrection=true`)는 무시하고, 반영 완료 대여 번호 보관 기간(90일)을 넘긴 날짜는
 * `recon_pending(LATE_EVENT)`에 남긴다. 그 외는 `usage_daily` 행 잠금 아래 재구성 보류(`REBUILDING`)를
 * 확인한 뒤 `reflected_rental` 유일 제약으로 1회만 반영한다(D-STT-15~17).
 */
@Service
@RequiredArgsConstructor
public class ReflectRideEnded {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String RECON_KIND_RENTAL = "RENTAL";
    private static final String PENDING_REASON_LATE_EVENT = "LATE_EVENT";
    private static final String REFLECT_SOURCE_EVENT = "EVENT";

    private final UsageAggregateRepository usageAggregateRepository;
    private final ReconHoldRepository reconHoldRepository;
    private final AnonKeyHasher anonKeyHasher;
    private final StatisticsProperties properties;
    private final DatabaseTime databaseTime;
    private final Clock clock;

    @Transactional
    public void execute(ReflectRideEndedCommand command) {
        if (command.isCorrection()) {
            return;
        }
        String tenantId = command.getTenantId();
        String rentalId = command.getRentalId();
        if (!rentalId.startsWith(tenantId + "-")) {
            throw new IllegalArgumentException(
                    "EV-RNT-03 대여 번호의 지자체가 봉투 tenantId와 다릅니다: tenantId=%s, rentalId=%s".formatted(tenantId, rentalId));
        }

        LocalDate startDate = command.getStartedAt().atZone(KST).toLocalDate();
        LocalDate todayKst = clock.instant().atZone(KST).toLocalDate();
        LocalDate oldestTrackableDate = todayKst.minusDays(properties.reflectedRentalRetentionDays());
        if (startDate.isBefore(oldestTrackableDate)) {
            if (reconHoldRepository.isScopeClosedForDate(tenantId, startDate)) {
                return;
            }
            // 재구성 커밋이 뒤늦은 대기를 지우지 못하도록 REBUILDING 보류 행을 잠그고 확인한다(D-STT-16·17).
            Instant now = databaseTime.now();
            Optional<RebuildHold> holdOpt = reconHoldRepository.findActiveHold(tenantId, RECON_KIND_RENTAL, startDate);
            if (holdOpt.isPresent()) {
                RebuildHold hold = holdOpt.get();
                if (!hold.holdExpiresAt().isBefore(now)) {
                    throw new ReconciliationInProgressException(
                            "일일 대조 재구성 중이라 반영을 보류합니다: tenantId=%s, date=%s, reconId=%d"
                                    .formatted(tenantId, startDate, hold.reconId()));
                }
                reconHoldRepository.expireHoldIfPast(hold.reconId(), now);
            }
            reconHoldRepository.insertPendingIfAbsent(
                    tenantId, RECON_KIND_RENTAL, startDate, PENDING_REASON_LATE_EVENT, now);
            return;
        }

        // 솔트 미설정을 DB 잠금 전에 감지한다(R-STT-02, D-STT-07).
        byte[] anonKey = command.isNoCharge() ? new byte[0] : anonKeyHasher.hash(command.getUserId());

        usageAggregateRepository.lockOrCreateDaily(tenantId, startDate, clock.instant());
        // 행 잠금을 잡은 직후 DB 시각으로 재구성 보류 만료 여부를 판정한다(디렉터리 설계 4.7).
        Instant now = databaseTime.now();

        Optional<RebuildHold> holdOpt = reconHoldRepository.findActiveHold(tenantId, RECON_KIND_RENTAL, startDate);
        if (holdOpt.isPresent()) {
            RebuildHold hold = holdOpt.get();
            if (!hold.holdExpiresAt().isBefore(now)) {
                throw new ReconciliationInProgressException("일일 대조 재구성 중이라 반영을 보류합니다: tenantId=%s, date=%s, reconId=%d"
                        .formatted(tenantId, startDate, hold.reconId()));
            }
            reconHoldRepository.expireHoldIfPast(hold.reconId(), now);
            reconHoldRepository.insertPendingIfAbsent(
                    tenantId, RECON_KIND_RENTAL, startDate, PENDING_REASON_LATE_EVENT, now);
        }

        int inserted = usageAggregateRepository.insertReflectedRentalIfAbsent(
                rentalId, tenantId, startDate, !command.isNoCharge(), REFLECT_SOURCE_EVENT);
        if (inserted == 0) {
            return;
        }

        if (command.isNoCharge()) {
            usageAggregateRepository.incrementUsageDaily(tenantId, startDate, 0, 0, now);
            return;
        }

        int addedUsers = usageAggregateRepository.insertDailyUserIfAbsent(tenantId, startDate, anonKey);
        usageAggregateRepository.incrementUsageDaily(tenantId, startDate, 1, addedUsers, now);
    }
}
