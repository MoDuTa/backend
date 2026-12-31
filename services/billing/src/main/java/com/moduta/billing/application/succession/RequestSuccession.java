package com.moduta.billing.application.succession;

import com.moduta.billing.application.succession.dto.RequestSuccessionCommand;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.application.succession.mapper.SuccessionResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLock;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.member.WithdrawalLockStatus;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.succession.SuccessionDecision;
import com.moduta.billing.domain.succession.SuccessionHoldReason;
import com.moduta.billing.domain.succession.SuccessionRecord;
import com.moduta.billing.domain.succession.SuccessionRejectReason;
import com.moduta.billing.domain.succession.SuccessionRequest;
import com.moduta.billing.domain.succession.SuccessionRequestRepository;
import com.moduta.billing.domain.succession.SuccessionState;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-23 이용권 승계(1~4단계). 기존 이용권 한 장을 발급, 승계 대기, 만료 미발급 가운데 하나로 저장하고 저장 번호와 최초 발급 상태를 답한다.
 *
 * <p>판정 중에 다른 서비스를 부르지 않는다. 회원 행을 먼저 잡아 구매, 탈퇴, 승계 대기 발급과 차례를 세운다.
 */
@Service
@RequiredArgsConstructor
public class RequestSuccession {

    private final MemberRepository members;
    private final WithdrawalLockRepository locks;
    private final TenantSnapshotRepository snapshots;
    private final SuccessionRequestRepository requests;
    private final PassRepository passes;
    private final SuccessionResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    public SuccessionResult execute(RequestSuccessionCommand command) {
        LogContext.businessId(command.getSuccessionRequestId());
        SuccessionRequest request = toRequest(command);
        try {
            return transaction.execute(status -> decide(request));
        } catch (DuplicateKeyException e) {
            // 회원이 다르면 회원 행으로 차례를 세우지 못한다. 먼저 저장된 같은 원본을 읽고 다시 판정한다
            return transaction.execute(status -> decide(request));
        }
    }

    /** 1단계. 같은 번호와 같은 원본의 기록을 먼저 보고, 처음 받은 건과 탈퇴 처리 중으로 거절했던 건만 판정한다. */
    private SuccessionResult decide(SuccessionRequest request) {
        requests.lockNumber(request.requestId());
        members.insertIfAbsent(request.userId());
        members.findByIdForUpdate(request.userId());
        Optional<SuccessionRecord> recorded = requests.findRecord(request.requestId());
        if (recorded.isPresent()) {
            requireSameContent(recorded.get(), request);
            if (!recorded.get().isWithdrawing()) {
                return mapper.toResult(request.requestId(), recorded.get());
            }
        }
        Optional<SuccessionRecord> stored =
                requests.findStoredByOrigin(request.tenantId(), request.sourceSystemId(), request.sourcePassId());
        if (stored.isPresent() && stored.get().userId().equals(request.userId())) {
            requireSameContent(stored.get(), request);
            requests.linkAlias(request.requestId(), stored.get().requestId());
            return mapper.toResult(request.requestId(), stored.get());
        }
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        SuccessionDecision decision = judge(request, stored.isPresent(), now);
        save(request, decision, recorded.isPresent(), now);
        return mapper.toResult(request.requestId(), decision);
    }

    /** E1. 기록을 바꾸지 않고 거절한다. */
    private static void requireSameContent(SuccessionRecord recorded, SuccessionRequest request) {
        if (!recorded.contentHash().equals(request.contentHash())) {
            throw new BusinessException(BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);
        }
    }

    /** 2단계. 탈퇴와 조건을 본다. */
    private SuccessionDecision judge(SuccessionRequest request, boolean isOwnedByOther, OffsetDateTime now) {
        // 커밋할 때까지 중지·종료가 적용되지 못하게 잡는다. 그사이 적용되면 보유자 알림(F-BIL-22)이 이 이용권을 보지 못한다
        if (snapshots
                .findForShare(request.tenantId())
                .filter(TenantSnapshot::isEnded)
                .isPresent()) {
            throw new BusinessException(BillingErrorCode.BIL_SUCCESSION_CLOSED);
        }
        if (request.hasInvalidTerms()) {
            return SuccessionDecision.held(SuccessionHoldReason.INVALID_TERMS);
        }
        List<WithdrawalLock> withdrawals = locks.findByUserId(request.userId());
        if (withdrawals.stream().anyMatch(lock -> lock.getStatus() == WithdrawalLockStatus.CONFIRMED)) {
            return SuccessionDecision.rejected(SuccessionRejectReason.WITHDRAWAL_CONFIRMED);
        }
        Optional<WithdrawalLock> processing =
                withdrawals.stream().filter(WithdrawalLock::isProcessing).findFirst();
        if (processing.isPresent()) {
            return SuccessionDecision.withdrawing(processing.get().getWithdrawalRequestId());
        }
        return isOwnedByOther ? SuccessionDecision.held(SuccessionHoldReason.OWNED_BY_OTHER) : applyRule(request, now);
    }

    /** 3단계. R-BIL-08의 표에서 위에서부터 처음 맞는 것 하나를 적용한다. */
    private SuccessionDecision applyRule(SuccessionRequest request, OffsetDateTime now) {
        if (request.isFinished(now.toInstant())) {
            return SuccessionDecision.stored(numbers.next(), SuccessionState.EXPIRED);
        }
        if (request.hasUnsupportedCondition()) {
            return SuccessionDecision.held(SuccessionHoldReason.UNSUPPORTED_CONDITION);
        }
        boolean mustWait =
                requests.isBlocked(request.userId(), request.tenantId(), now) || hasEarlierWaiting(request, now);
        return SuccessionDecision.stored(numbers.next(), mustWait ? SuccessionState.WAITING : SuccessionState.ISSUED);
    }

    /** 먼저 받은 승계 대기를 앞질러 발급하지 않는다(D-BIL-65). 원래 기한이 지난 것은 발급될 일이 없어 빼고 본다. */
    private boolean hasEarlierWaiting(SuccessionRequest request, OffsetDateTime now) {
        return requests.findWaiting(request.userId(), request.tenantId()).stream()
                .anyMatch(waiting -> !waiting.isExpired(now.toInstant()));
    }

    private void save(
            SuccessionRequest request, SuccessionDecision decision, boolean isWithdrawing, OffsetDateTime now) {
        if (!isWithdrawing) {
            requests.insert(request, decision, now);
        } else if (requests.redecideIfWithdrawing(request.requestId(), decision, now) == 0) {
            throw new IllegalStateException("회원 행을 잡은 동안 승계 요청의 결과가 바뀌었습니다: " + request.requestId());
        }
        @Nullable SuccessionState state = decision.initialState();
        if (state == SuccessionState.ISSUED) {
            passes.insert(Pass.issueSuccession(
                    numbers.next(), request.userId(), request.tenantId(), request.requestId(), request.terms(), now));
        }
    }

    private static SuccessionRequest toRequest(RequestSuccessionCommand command) {
        return new SuccessionRequest(
                command.getSuccessionRequestId(),
                command.getUserId(),
                command.getTenantId(),
                command.getSourceSystemId(),
                command.getSourcePassId(),
                command.getProductName(),
                command.isUsed(),
                command.getRideMinutes(),
                command.getValidDays(),
                command.getSourceStartedAt(),
                command.getSourceExpiresAt(),
                command.getSourceStatus(),
                command.getUnsupportedConditions());
    }
}
