package com.moduta.mileage.application.payment;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_BALANCE_INSUFFICIENT;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_HOLD_CONFLICT;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_HOLD_SEQ_STALE;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_IDEMPOTENCY_KEY_MISMATCH;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_PAYMENT_CLOSED;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_USER_WITHDRAWN;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.MileageErrorCode;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.MileageAccountRow;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.PaymentHoldRow;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.PaymentMileageRow;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-07 결제 마일리지 보류 (API-MIL-11).
 *
 * <p>잠금 순서는 mileage_account → payment_mileage로 고정한다.
 * 잔액 부족·탈퇴 거절(REJECTED) 행을 커밋으로 남긴 뒤 409 오류를 반환해야 하므로
 * TransactionTemplate으로 커밋 후 예외를 던진다.
 */
@Service
@RequiredArgsConstructor
public class ReservePaymentMileage {

    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[0-9]{3}$");
    private static final Duration INITIAL_CHECK_DELAY = Duration.ofMinutes(5);

    private final TransactionTemplate transactionTemplate;
    private final PaymentHoldRepository repository;
    private final DatabaseTime databaseTime;

    public Result execute(@Nullable String idempotencyKey, Command command) {
        ValidatedCommand validated = validateCommand(idempotencyKey, command);

        TxOutcome outcome = transactionTemplate.execute(status -> executeInTx(validated));
        if (outcome == null) {
            throw new IllegalStateException("보류 트랜잭션 결과가 비어 있습니다.");
        }
        if (outcome.errorCode() != null) {
            throw new BusinessException(outcome.errorCode());
        }
        Result result = outcome.result();
        if (result == null) {
            throw new IllegalStateException("보류 성공 결과가 비어 있습니다.");
        }
        return result;
    }

    private TxOutcome executeInTx(ValidatedCommand command) {
        // 잠금 순서 1: mileage_account
        MileageAccountRow account = repository.lockOrCreateAccount(command.userId());

        // 잠금 순서 2: payment_mileage
        boolean brandNew = repository.insertPaymentMileageIfAbsent(
                command.paymentId(), command.userId(), command.tenantId(), command.requestSeq());
        PaymentMileageRow pm = repository
                .lockPaymentMileage(command.paymentId())
                .orElseThrow(() -> new IllegalStateException("payment_mileage 행이 없습니다: " + command.paymentId()));

        // DatabaseTime 계약: 행 잠금을 획득한 뒤에 현재 시각을 읽어 잠금 대기 시간이 보류 기한에 섞이지 않게 한다
        Instant now = databaseTime.now();

        // E2: 이미 끝난 결제면 차수·재시도 여부와 무관하게 409 MIL_PAYMENT_CLOSED
        if (pm.closed()) {
            return TxOutcome.fail(MIL_PAYMENT_CLOSED);
        }

        if (!brandNew) {
            if (command.requestSeq() < pm.latestSeq()) {
                return TxOutcome.fail(MIL_HOLD_SEQ_STALE);
            }
            if (command.requestSeq() == pm.latestSeq()) {
                return handleSameSeqRetry(command);
            }
            if (!pm.userId().equals(command.userId()) || !pm.tenantId().equals(command.tenantId())) {
                return TxOutcome.fail(MIL_HOLD_CONFLICT);
            }
            repository.advanceLatestSeqIfOpen(command.paymentId(), command.requestSeq());
        }

        // D-MIL-08: 탈퇴한 이용자는 기존 HELD를 풀지 않고(ck_acct_withdrawn 유지) REJECTED(WITHDRAWN) 기록 후 409 반환
        if (account.withdrawn()) {
            repository.insertRejected(
                    command.paymentId(),
                    command.requestSeq(),
                    command.userId(),
                    command.tenantId(),
                    command.amount(),
                    "WITHDRAWN");
            return TxOutcome.fail(MIL_USER_WITHDRAWN);
        }

        if (!brandNew) {
            // uq_hold_active 충족: 더 큰 차수 보류 전 기존 HELD를 먼저 SUPERSEDED로 풀고 보류액 복원
            Optional<PaymentHoldRow> activeHold = repository.findActiveHold(command.paymentId());
            if (activeHold.isPresent()) {
                PaymentHoldRow prev = activeHold.get();
                repository.releaseHold(prev.paymentId(), prev.requestSeq(), "SUPERSEDED", now);
                repository.releaseHoldOnly(prev.userId(), prev.earnedAmount(), prev.migratedAmount());
                account = repository.lockOrCreateAccount(command.userId());
            }
        }

        // E1: 사용 가능 잔액 부족 시 REJECTED(INSUFFICIENT) 기록 후 409 반환
        if (account.availableBalance() < command.amount()) {
            repository.insertRejected(
                    command.paymentId(),
                    command.requestSeq(),
                    command.userId(),
                    command.tenantId(),
                    command.amount(),
                    "INSUFFICIENT");
            return TxOutcome.fail(MIL_BALANCE_INSUFFICIENT);
        }

        // R-MIL-04·D-MIL-28: 이관 가용 잔액 먼저, 부족분을 적립 잔액에서 보류
        int migratedPart = (int) Math.min(account.migratedAvailable(), command.amount());
        int earnedPart = command.amount() - migratedPart;

        repository.insertHeld(
                command.paymentId(),
                command.requestSeq(),
                command.userId(),
                command.tenantId(),
                command.amount(),
                migratedPart,
                earnedPart,
                now,
                now.plus(INITIAL_CHECK_DELAY));
        repository.addHoldToAccount(command.userId(), earnedPart, migratedPart);

        return TxOutcome.ok(new Result(command.paymentId(), command.requestSeq(), "HELD", command.amount(), now));
    }

    private TxOutcome handleSameSeqRetry(ValidatedCommand command) {
        Optional<PaymentHoldRow> existingOpt = repository.findHold(command.paymentId(), command.requestSeq());
        if (existingOpt.isEmpty()) {
            return TxOutcome.fail(MIL_HOLD_CONFLICT);
        }
        PaymentHoldRow existing = existingOpt.get();
        if (!existing.userId().equals(command.userId())
                || !existing.tenantId().equals(command.tenantId())
                || existing.amount() != command.amount()) {
            return TxOutcome.fail(MIL_HOLD_CONFLICT);
        }
        return switch (existing.status()) {
            case "HELD" ->
                TxOutcome.ok(new Result(
                        existing.paymentId(),
                        existing.requestSeq(),
                        "HELD",
                        existing.amount(),
                        existing.heldAt() == null ? databaseTime.now() : existing.heldAt()));
            case "REJECTED" ->
                TxOutcome.fail(
                        "WITHDRAWN".equals(existing.rejectReason()) ? MIL_USER_WITHDRAWN : MIL_BALANCE_INSUFFICIENT);
            default -> TxOutcome.fail(MIL_PAYMENT_CLOSED);
        };
    }

    private static ValidatedCommand validateCommand(@Nullable String idempotencyKey, Command command) {
        String paymentId = command.paymentId();
        String userId = command.userId();
        String tenantId = command.tenantId();
        if (paymentId == null
                || paymentId.isBlank()
                || paymentId.length() > 40
                || command.requestSeq() < 1L
                || userId == null
                || userId.isBlank()
                || userId.length() > 40
                || tenantId == null
                || !TENANT_ID_PATTERN.matcher(tenantId).matches()
                || command.amount() < 1) {
            throw new BusinessException(MIL_INVALID_REQUEST);
        }
        String expectedKey = paymentId + ":" + command.requestSeq();
        if (idempotencyKey == null || !expectedKey.equals(idempotencyKey.strip())) {
            throw new BusinessException(MIL_IDEMPOTENCY_KEY_MISMATCH);
        }
        return new ValidatedCommand(paymentId, command.requestSeq(), userId, tenantId, command.amount());
    }

    private record ValidatedCommand(String paymentId, long requestSeq, String userId, String tenantId, int amount) {}

    private record TxOutcome(
            @Nullable Result result, @Nullable MileageErrorCode errorCode) {
        static TxOutcome ok(Result result) {
            return new TxOutcome(result, null);
        }

        static TxOutcome fail(MileageErrorCode errorCode) {
            return new TxOutcome(null, errorCode);
        }
    }

    public record Command(
            @Nullable String paymentId,
            long requestSeq,
            @Nullable String userId,
            @Nullable String tenantId,
            int amount) {}

    public record Result(String paymentId, long requestSeq, String status, int amount, Instant heldAt) {}
}
