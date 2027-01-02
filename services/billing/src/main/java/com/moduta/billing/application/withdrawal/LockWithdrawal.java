package com.moduta.billing.application.withdrawal;

import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalBlock;
import com.moduta.billing.domain.member.WithdrawalLock;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.member.WithdrawalLockStatus;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-13 회원 탈퇴 전 청구 확인. 남은 청구 거래가 없을 때만 새 구매와 대여를 막는다. 해제와 확정은 F-BIL-20이 한다. */
@Service
@RequiredArgsConstructor
public class LockWithdrawal {

    private final MemberRepository members;
    private final WithdrawalLockRepository locks;
    private final ArrearsRepository arrears;
    private final PassRepository passes;
    private final DatabaseTime databaseTime;

    /**
     * 회원 행을 먼저 잡아 구매, 이용권 사용 표시, 미납 등록과 차례를 세운다(ERD 3.1). 확인한 뒤 잠그기 전에 새 거래가 생기지 않는다.
     *
     * <p>거절한 요청은 기록하지 않아, 같은 번호로 다시 오면 그때의 거래로 다시 판정한다.
     */
    @Transactional
    public LockWithdrawalResult execute(LockWithdrawalCommand command) {
        String userId = command.getUserId();
        String requestId = command.getWithdrawalRequestId();
        LogContext.businessId(requestId);
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);

        // DB에 저장되는 자릿수로 맞춰야 다시 온 같은 요청의 시각이 저장한 값과 같다
        Instant acceptedAt = command.getAcceptedAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        List<WithdrawalLock> recorded = locks.findByUserId(userId);
        Optional<WithdrawalLock> active =
                recorded.stream().filter(WithdrawalLock::isProcessing).findFirst();
        Optional<WithdrawalLock> same = recorded.stream()
                .filter(lock -> lock.getWithdrawalRequestId().equals(requestId))
                .findFirst();
        if (same.isPresent()) {
            return answerSame(same.get(), acceptedAt, active);
        }
        if (recorded.stream().anyMatch(lock -> lock.preventsRequestAcceptedAt(acceptedAt))) {
            return notLocked(null, active);
        }

        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        // 더 늦은 요청이 왔으면 앞 요청은 account에서 끝난 것이다. 새 요청을 거절하더라도 앞 잠금은 남기지 않는다(D-BIL-63)
        active.ifPresent(lock ->
                locks.closeIfProcessing(userId, lock.getWithdrawalRequestId(), WithdrawalLockStatus.REPLACED, now));
        List<WithdrawalBlock> blocks = locks.findBlocks(userId);
        if (!blocks.isEmpty()) {
            return blocked(userId, blocks);
        }
        int remainingPassCount = passes.countUnexpired(userId, now);
        locks.insert(WithdrawalLock.create(userId, requestId, acceptedAt, remainingPassCount));
        return locked(remainingPassCount);
    }

    /** 다시 온 같은 요청은 그사이 생긴 거래를 보지 않고 저장한 상태로 답한다. */
    private static LockWithdrawalResult answerSame(
            WithdrawalLock same, Instant acceptedAt, Optional<WithdrawalLock> active) {
        if (same.hasOtherAcceptedAt(acceptedAt)) {
            throw new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT);
        }
        return same.isProcessing() ? locked(same.getRemainingPassCount()) : notLocked(same.getStatus(), active);
    }

    private static LockWithdrawalResult locked(@Nullable Integer remainingPassCount) {
        return LockWithdrawalResult.builder()
                .result(LockWithdrawalResult.LOCKED)
                .lockStatus(WithdrawalLockStatus.PROCESSING.name())
                .remainingPassCount(remainingPassCount)
                .build();
    }

    private static LockWithdrawalResult notLocked(
            @Nullable WithdrawalLockStatus status, Optional<WithdrawalLock> active) {
        return LockWithdrawalResult.builder()
                .result(LockWithdrawalResult.NOT_LOCKED)
                .lockStatus(status == null ? null : status.name())
                .activeWithdrawalRequestId(
                        active.map(WithdrawalLock::getWithdrawalRequestId).orElse(null))
                .build();
    }

    private LockWithdrawalResult blocked(String userId, List<WithdrawalBlock> blocks) {
        boolean hasArrears = blocks.stream().anyMatch(block -> block.reason() == WithdrawalBlock.Reason.ARREARS);
        return LockWithdrawalResult.builder()
                .result(LockWithdrawalResult.BLOCKED)
                .blocks(blocks.stream()
                        .map(block -> LockWithdrawalResult.Block.builder()
                                .reason(block.reason().name())
                                .count(block.count())
                                .build())
                        .toList())
                .unpaidTotal(hasArrears ? arrears.sumUnpaidAmount(userId) : null)
                .build();
    }
}
