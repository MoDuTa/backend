package com.moduta.mileage.application.payment;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.MileageAccountRow;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.UseBreakdown;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-MIL-07 환불 완료(EV-PAY-02) 복구 및 F-MIL-11 환불 복구 대조 보충 처리.
 *
 * <p>원 결제의 적립분 한도 내에서 적립 잔액 먼저, 남은 몫을 이관 가용 잔액으로 복구한다(R-MIL-04).
 * 탈퇴한 이용자는 복구하지 않고 EXPIRE(REFUND)로 소멸 기록하며, 적립분만 회계연도 소멸 총액에 더한다(E3).
 */
@Service
@RequiredArgsConstructor
public class RestoreRefundMileage {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final PaymentHoldRepository repository;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    @Transactional
    public Outcome execute(Command command) {
        if (command.mileageRestoreAmount() <= 0) {
            return Outcome.SKIPPED_ZERO;
        }

        // 잠금 순서 1: mileage_account
        MileageAccountRow account = repository.lockOrCreateAccount(command.userId());

        // uq_ledger_refund 사전 확인: 동일 refund_reason_id가 이미 있고 금액이 다르면 F-MIL-11 불일치 신호 반환
        Optional<Integer> existingAmount = repository.findRefundLedgerAbsAmount(command.refundReasonId());
        if (existingAmount.isPresent()) {
            return existingAmount.get() == command.mileageRestoreAmount()
                    ? Outcome.ALREADY_APPLIED
                    : Outcome.AMOUNT_CONFLICT;
        }

        // R-MIL-04: 원 결제 적립분 한도 내에서 적립 먼저, 나머지를 이관으로 배분
        Optional<UseBreakdown> useBreakdownOpt = repository.findUseBreakdown(command.paymentId());
        int earnedRestore;
        int migratedRestore;
        if (useBreakdownOpt.isPresent()) {
            int alreadyRestoredEarned = repository.sumRestoredEarnedByPayment(command.paymentId());
            int remainingEarnedCap = Math.max(0, useBreakdownOpt.get().earnedUsed() - alreadyRestoredEarned);
            earnedRestore = Math.min(command.mileageRestoreAmount(), remainingEarnedCap);
            migratedRestore = command.mileageRestoreAmount() - earnedRestore;
        } else {
            // 원 결제 USE 원장이 아직 없거나 확인 불가한 경우 전액 적립분으로 보수적 배분
            earnedRestore = command.mileageRestoreAmount();
            migratedRestore = 0;
        }

        Instant now = databaseTime.now();
        LocalDate usageMonth = command.completedAt().atOffset(KST).toLocalDate().withDayOfMonth(1);

        if (account.withdrawn()) {
            // E3: 탈퇴한 이용자의 환불 복구 -> 잔액은 바꾸지 않고 EXPIRE(REFUND) 소멸 기록
            boolean inserted = repository.insertRefundExpireLedgerIfAbsent(
                    businessNumbers.next(),
                    command.userId(),
                    command.tenantId(),
                    command.mileageRestoreAmount(),
                    earnedRestore,
                    migratedRestore,
                    now,
                    command.paymentId(),
                    command.refundReasonId(),
                    command.completedAt());
            if (!inserted) {
                return Outcome.ALREADY_APPLIED;
            }
            repository.addTenantMonthUsage(usageMonth, command.tenantId(), -command.mileageRestoreAmount());
            int fiscalYear = command.completedAt().atOffset(KST).getYear();
            repository.addAnnualExpiredEarned(fiscalYear, earnedRestore);
            repository.distributeWithdrawnMigratedExpiration(command.userId(), migratedRestore);
            return Outcome.APPLIED;
        }

        boolean inserted = repository.insertRefundRestoreLedgerIfAbsent(
                businessNumbers.next(),
                command.userId(),
                command.tenantId(),
                command.mileageRestoreAmount(),
                earnedRestore,
                migratedRestore,
                now,
                command.paymentId(),
                command.refundReasonId(),
                command.completedAt());
        if (!inserted) {
            return Outcome.ALREADY_APPLIED;
        }
        repository.addRefundRestoreToAccount(command.userId(), earnedRestore, migratedRestore);
        repository.addTenantMonthUsage(usageMonth, command.tenantId(), -command.mileageRestoreAmount());
        return Outcome.APPLIED;
    }

    public enum Outcome {
        APPLIED,
        ALREADY_APPLIED,
        SKIPPED_ZERO,
        AMOUNT_CONFLICT
    }

    public record Command(
            String paymentId,
            String refundReasonId,
            String userId,
            String tenantId,
            int mileageRestoreAmount,
            Instant completedAt) {}
}
