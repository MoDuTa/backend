package com.moduta.mileage.application.payment;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.MileageAccountRow;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.PaymentHoldRow;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.PaymentMileageRow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-MIL-07 결제 종료(EV-PAY-01) 및 F-MIL-08 자동 대사 결과 반영.
 *
 * <p>잠금 순서는 mileage_account → payment_mileage로 고정한다.
 * 성공(SUCCESS)이면 final_seq와 일치하는 보류를 사용 확정하고 앞 차수 보류는 EARLIER_SEQ로 푼다.
 * 미완료(FAILED·CANCELED·EXPIRED·NOT_FOUND)이면 활성 회원은 보류를 풀고, 탈퇴 회원은 소멸(EXPIRE/HOLD)로 기록한다.
 */
@Service
@RequiredArgsConstructor
public class ClosePaymentMileage {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final PaymentHoldRepository repository;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(Command command) {
        // EV-PAY-01: 마일리지 마지막 차수가 없는 결제는 보류를 요청한 적이 없어 넘긴다
        if ("EVENT".equals(command.closedBy()) && command.mileageLastSeq() == null) {
            return;
        }

        Instant now = databaseTime.now();
        Instant effectiveClosedAt = command.closedAt() != null ? command.closedAt() : now;
        String payResult = mapPayResult(command.rawStatus());
        long minLatestSeq = command.mileageLastSeq() == null ? 0L : command.mileageLastSeq();
        // ck_pmil_closed: final_seq는 pay_result = 'SUCCESS'일 때만 저장한다
        Long finalSeq = "SUCCESS".equals(payResult) ? command.mileageLastSeq() : null;

        // 잠금 순서 1: mileage_account
        MileageAccountRow account = repository.lockOrCreateAccount(command.userId());

        // 잠금 순서 2: payment_mileage (보류보다 먼저 도착한 종료 이벤트도 해제 기록으로 저장)
        repository.insertPaymentMileageIfAbsent(
                command.paymentId(), command.userId(), command.tenantId(), minLatestSeq);
        PaymentMileageRow pm = repository
                .lockPaymentMileage(command.paymentId())
                .orElseThrow(() -> new IllegalStateException("payment_mileage 행이 없습니다: " + command.paymentId()));

        if (pm.closed()) {
            return;
        }

        boolean closedNow = repository.closePaymentIfOpen(
                command.paymentId(), payResult, finalSeq, command.closedBy(), effectiveClosedAt, minLatestSeq);
        if (!closedNow) {
            return;
        }

        Optional<PaymentHoldRow> activeHoldOpt = repository.findActiveHold(command.paymentId());
        if (activeHoldOpt.isEmpty()) {
            return;
        }
        PaymentHoldRow hold = activeHoldOpt.get();

        if ("SUCCESS".equals(payResult)) {
            if (finalSeq != null && hold.requestSeq() == finalSeq) {
                // 마지막 차수 보류 사용 확정
                repository.confirmHold(hold.paymentId(), hold.requestSeq(), effectiveClosedAt);
                repository.confirmHoldDeduction(hold.userId(), hold.earnedAmount(), hold.migratedAmount());
                boolean ledgerInserted = repository.insertUseLedgerIfAbsent(
                        businessNumbers.next(),
                        hold.userId(),
                        hold.tenantId(),
                        hold.amount(),
                        hold.earnedAmount(),
                        hold.migratedAmount(),
                        effectiveClosedAt,
                        hold.paymentId());
                if (ledgerInserted) {
                    LocalDate usageMonth =
                            effectiveClosedAt.atOffset(KST).toLocalDate().withDayOfMonth(1);
                    repository.addTenantMonthUsage(usageMonth, hold.tenantId(), hold.amount());
                }
            } else {
                // 마지막 승인 요청의 사용액이 0P였거나 더 나중 차수인 경우 앞 차수 보류를 푼다
                releaseOrExpireHold(hold, account, "EARLIER_SEQ", effectiveClosedAt);
            }
        } else {
            // FAILED, CANCELED, EXPIRED, NOT_FOUND
            releaseOrExpireHold(hold, account, "PAY_NOT_COMPLETED", effectiveClosedAt);
        }
    }

    private void releaseOrExpireHold(
            PaymentHoldRow hold, MileageAccountRow account, String activeReleaseCause, Instant closedAt) {
        if (account.withdrawn()) {
            // F-MIL-07 2단계·F-MIL-09 2단계: 탈퇴 확정 뒤 미완료 보류는 해제하지 않고 출처별로 소멸 기록한다
            repository.releaseHold(hold.paymentId(), hold.requestSeq(), "EXPIRED_WITHDRAWN", closedAt);
            repository.expireHeldForWithdrawn(hold.userId(), hold.earnedAmount(), hold.migratedAmount());
            boolean inserted = repository.insertHoldExpireLedgerIfAbsent(
                    businessNumbers.next(),
                    hold.userId(),
                    hold.tenantId(),
                    hold.amount(),
                    hold.earnedAmount(),
                    hold.migratedAmount(),
                    closedAt,
                    hold.paymentId());
            if (inserted) {
                int fiscalYear = closedAt.atOffset(KST).getYear();
                repository.addAnnualExpiredEarned(fiscalYear, hold.earnedAmount());
                repository.distributeWithdrawnMigratedExpiration(hold.userId(), hold.migratedAmount());
            }
        } else {
            repository.releaseHold(hold.paymentId(), hold.requestSeq(), activeReleaseCause, closedAt);
            repository.releaseHoldOnly(hold.userId(), hold.earnedAmount(), hold.migratedAmount());
        }
    }

    private static String mapPayResult(String rawStatus) {
        return switch (rawStatus) {
            case "SUCCEEDED", "SUCCESS" -> "SUCCESS";
            case "FAILED" -> "FAILED";
            case "CANCELED" -> "CANCELED";
            case "EXPIRED" -> "EXPIRED";
            case "NOT_FOUND" -> "NOT_FOUND";
            default -> throw new IllegalArgumentException("지원하지 않는 결제 종료 상태입니다: " + rawStatus);
        };
    }

    public record Command(
            String paymentId,
            String userId,
            String tenantId,
            String rawStatus,
            @Nullable Instant closedAt,
            @Nullable Long mileageLastSeq,
            String closedBy) {}
}
