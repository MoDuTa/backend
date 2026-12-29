package com.moduta.mileage.application.withdrawal;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.migration.MigrationRepository;
import com.moduta.mileage.domain.migration.MigrationRepository.AccountRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRow;
import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-MIL-09 회원 탈퇴 마일리지 소멸(EV-ACC-04, D-MIL-07·08·28·40·43).
 *
 * <p>잠금 순서를 mileage_account → migration → migration_tenant_total(tenant_id 오름차순)으로 고정해
 * 이관 저장·정정 및 결제 종결과의 교착을 방지한다.
 */
@Service
@RequiredArgsConstructor
public class ExpireWithdrawnMileage {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final MigrationRepository migrationRepository;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(Command command) {
        // 잠금 순서 1: mileage_account
        AccountRow account = migrationRepository.lockOrCreateAccount(command.userId());
        if (account.withdrawn()) {
            return;
        }

        long expiredEarned = account.availableEarned();
        long expiredMigrated = account.availableMigrated();
        long totalExpired = expiredEarned + expiredMigrated;

        if (!migrationRepository.markAccountWithdrawn(command.userId(), command.confirmedAt())) {
            return;
        }

        if (totalExpired > 0L) {
            migrationRepository.insertWithdrawalExpireLedgerIfAbsent(
                    businessNumbers.next(),
                    command.userId(),
                    totalExpired,
                    expiredEarned,
                    expiredMigrated,
                    command.confirmedAt());
        }

        // D-MIL-07·28: 적립 잔액 소멸분만 회계연도 남은 예산(expired_earned_total)에 복원
        if (expiredEarned > 0L) {
            int fiscalYear = command.confirmedAt().atOffset(KST).getYear();
            migrationRepository.addAnnualExpiredEarned(fiscalYear, expiredEarned);
        }

        // 잠금 순서 2: AVAILABLE 이관 기록 전체를 EXPIRED로 전환하고 이관 소멸분을 D-MIL-43 비율로 배분
        List<MigrationRow> availableMigrations = migrationRepository.lockAvailableMigrationsByUser(command.userId());
        if (!availableMigrations.isEmpty()) {
            long[] shares = computeProportionalShares(availableMigrations, expiredMigrated);
            Map<String, Long> tenantExpiredShares = new TreeMap<>();
            for (int i = 0; i < availableMigrations.size(); i++) {
                MigrationRow m = availableMigrations.get(i);
                long share = shares[i];
                migrationRepository.markMigrationExpired(m.migrationId(), share, command.confirmedAt());
                if (share > 0L) {
                    tenantExpiredShares.merge(m.tenantId(), share, Long::sum);
                }
            }
            for (Map.Entry<String, Long> entry : tenantExpiredShares.entrySet()) {
                migrationRepository.addTenantExpiredTotal(entry.getKey(), entry.getValue());
            }
        }

        // F-MIL-09 3단계·E1: 잔액이 0P여도 잔액 부족 보류 정정을 같은 트랜잭션에서 WITHDRAWN 거절 확정(ERD 3.23: 확정 시각은 DB 현재 시각)
        migrationRepository.rejectAllHeldAdjustmentsOnWithdrawal(command.userId(), databaseTime.now());
    }

    private static long[] computeProportionalShares(List<MigrationRow> migrations, long expiredMigrated) {
        long[] shares = new long[migrations.size()];
        if (expiredMigrated <= 0L) {
            return shares;
        }
        long totalPoints = 0L;
        int firstPositiveIndex = -1;
        for (int i = 0; i < migrations.size(); i++) {
            int pts = migrations.get(i).currentPoints();
            if (pts > 0) {
                totalPoints += pts;
                if (firstPositiveIndex < 0) {
                    firstPositiveIndex = i;
                }
            }
        }
        if (totalPoints <= 0L || firstPositiveIndex < 0) {
            return shares;
        }
        long distributed = 0L;
        BigInteger expiredBig = BigInteger.valueOf(expiredMigrated);
        BigInteger totalBig = BigInteger.valueOf(totalPoints);
        for (int i = 0; i < migrations.size(); i++) {
            int pts = migrations.get(i).currentPoints();
            if (pts > 0) {
                shares[i] = expiredBig
                        .multiply(BigInteger.valueOf(pts))
                        .divide(totalBig)
                        .longValueExact();
                distributed += shares[i];
            }
        }
        // D-MIL-43: 1P 미만 끝수는 가장 최근에 저장한(stored_at DESC) 양수 기록에 붙임
        shares[firstPositiveIndex] += (expiredMigrated - distributed);
        return shares;
    }

    public record Command(String userId, Instant confirmedAt) {}
}
