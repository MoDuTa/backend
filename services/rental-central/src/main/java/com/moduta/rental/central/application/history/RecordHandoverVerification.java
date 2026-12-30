package com.moduta.rental.central.application.history;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverComparison;
import com.moduta.rental.central.domain.handover.HandoverDigestRepository;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-34 중앙 이용 내역 반영(철거 전 3·4단계, 인수 검증 기록). 원본의 요약을 나눠 받아 마지막 묶음에서 대조를 확정한다.
 *
 * <p>묶음을 넣고 커밋한 뒤 새 트랜잭션에서 대조한다. 대조와 권한별 조회가 같은 시점의 자료를 봐야 하기 때문이다(ERD 3.43).
 */
@Service
public class RecordHandoverVerification {

    private final HandoverVerificationRepository verifications;
    private final HandoverDigestRepository digests;
    private final PreservedRideCheck rideCheck;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;
    private final TransactionTemplate snapshot;

    public RecordHandoverVerification(
            HandoverVerificationRepository verifications,
            HandoverDigestRepository digests,
            PreservedRideCheck rideCheck,
            DatabaseTime databaseTime,
            PlatformTransactionManager transactions) {
        this.verifications = verifications;
        this.digests = digests;
        this.rideCheck = rideCheck;
        this.databaseTime = databaseTime;
        this.transaction = new TransactionTemplate(transactions);
        this.snapshot = new TransactionTemplate(transactions);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public RecordHandoverVerificationResult execute(RecordHandoverVerificationCommand command) {
        Optional<RecordHandoverVerificationResult> confirmed =
                Objects.requireNonNull(transaction.execute(status -> receive(command)));
        if (confirmed.isPresent()) {
            return confirmed.get();
        }
        if (!command.isLastChunk()) {
            return new RecordHandoverVerificationResult(
                    command.getRound().verifyRound(), command.getSourceCount(), null, null);
        }
        try {
            return Objects.requireNonNull(snapshot.execute(status -> confirm(command)));
        } catch (DuplicateKeyException e) {
            // 같은 차수의 확정이 겹쳤다. 먼저 커밋한 것으로 답한다
            return findConfirmed(command).orElseThrow(() -> e);
        }
    }

    /** 묶음을 넣는다. 이미 확정한 차수면 넣지 않고 그 결과를 돌려준다. */
    private Optional<RecordHandoverVerificationResult> receive(RecordHandoverVerificationCommand command) {
        HandoverRound round = command.getRound();
        String prefix = round.prevTenantId() + "-";
        if (!command.getSourceDigest().stream()
                .allMatch(source -> source.rideId().startsWith(prefix))) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        if (verifications.existsOtherEnd(round.prevTenantId(), round.endAppliedNo())) {
            throw new BusinessException(RentalErrorCode.RNT_HANDOVER_NOT_READY);
        }
        Optional<RecordHandoverVerificationResult> confirmed = findConfirmed(command);
        if (confirmed.isPresent()) {
            return confirmed;
        }
        checkNotSwitched(round);
        digests.insertIfAbsent(round, command.getBaseAt(), command.getSourceDigest());
        return Optional.empty();
    }

    private RecordHandoverVerificationResult confirm(RecordHandoverVerificationCommand command) {
        HandoverRound round = command.getRound();
        // 앞 요청이 확정하면서 묶음을 지웠을 수 있어 세기 전에 다시 본다
        Optional<RecordHandoverVerificationResult> confirmed = findConfirmed(command);
        if (confirmed.isPresent()) {
            return confirmed.get();
        }
        checkNotSwitched(round);
        int sourceCount = command.getSourceCount();
        if (digests.count(round, command.getBaseAt()) != sourceCount) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }

        HandoverComparison comparison = digests.compare(round, command.getBaseAt());
        HandoverQueryResults queryResults = rideCheck.check(round.prevTenantId());
        HandoverVerification verification = new HandoverVerification(
                round.endAppliedNo(),
                round.verifyRound(),
                command.getBaseAt(),
                comparison.matches(sourceCount) && queryResults.isAllSuccess(),
                databaseTime.now().atOffset(ZoneOffset.UTC),
                sourceCount,
                comparison.receivedCount(),
                comparison.missingCount(),
                comparison.mismatchCount(),
                queryResults,
                null,
                null);
        // 묶음을 먼저 지우면 확정이 겹쳤을 때 늦은 쪽이 유일 제약이 아니라 직렬화 오류로 끝난다
        verifications.insert(round.prevTenantId(), verification, command.getVerifiedBy());
        digests.delete(round);
        return new RecordHandoverVerificationResult(round.verifyRound(), sourceCount, verification, comparison);
    }

    /** 이미 확정한 차수의 결과. 다른 원본으로 온 것은 거절한다(D-RNT-210). */
    private Optional<RecordHandoverVerificationResult> findConfirmed(RecordHandoverVerificationCommand command) {
        return verifications.find(command.getRound()).map(verification -> {
            if (!verification.isSameSource(command.getBaseAt(), command.getSourceCount())) {
                throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
            }
            return new RecordHandoverVerificationResult(
                    verification.verifyRound(), verification.sourceCount(), verification, null);
        });
    }

    private void checkNotSwitched(HandoverRound round) {
        if (verifications.isSwitched(round.prevTenantId())) {
            throw new BusinessException(RentalErrorCode.RNT_HANDOVER_SWITCHED);
        }
    }
}
