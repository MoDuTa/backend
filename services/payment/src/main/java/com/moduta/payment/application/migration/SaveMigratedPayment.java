package com.moduta.payment.application.migration;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentResult;
import com.moduta.payment.application.migration.mapper.MigratedPaymentMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPayment;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import com.moduta.payment.domain.migration.MigratedPaymentRejectReason;
import com.moduta.payment.domain.migration.MigratedPaymentRepository;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-10 기존 서비스 결제 저장. 보여 주기만 할 결제라 상태 이력과 이벤트를 남기지 않는다(R-PAY-07). */
@Service
@RequiredArgsConstructor
public class SaveMigratedPayment {

    private final MigratedPaymentRepository payments;
    private final MigratedPaymentMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseNow databaseNow;

    /**
     * 저장하거나 처음 결과를 돌려준다. 이미 저장한 건인지를 보관 기간보다 먼저 확인해, 응답을 잃고 다시 보낸 건이 거절로 바뀌지 않게 한다(D-PAY-27).
     *
     * @throws BusinessException 같은 반영 요청 번호이거나 같은 원본인데 내용이 다를 때, 같은 반영 요청 번호가 다른 지자체나 다른 회원으로 왔을 때(E2)
     */
    @Transactional
    public SaveMigratedPaymentResult execute(SaveMigratedPaymentCommand command) {
        LogContext.businessId(command.getReflectRequestId());
        String contentHash = command.contentHash();
        Optional<SaveMigratedPaymentResult> existing = findSaved(command, contentHash);
        if (existing.isPresent()) {
            return existing.get();
        }
        OffsetDateTime now = databaseNow.get();
        MigratedPayment payment = mapper.toPayment(command, numbers.next(), contentHash, now);
        if (payment.isRetentionOverAt(now)) {
            return rejected(command, MigratedPaymentRejectReason.RETENTION_EXPIRED);
        }
        payments.insertIfAbsent(payment);
        // 함께 온 요청이 먼저 저장했으면 넣지 못하므로 처음부터 다시 찾는다. 넣었어도 저장한 값으로 답해 다시 온 요청의 답과 같게 한다
        return findSaved(command, contentHash).orElseThrow();
    }

    private Optional<SaveMigratedPaymentResult> findSaved(SaveMigratedPaymentCommand command, String contentHash) {
        String requestId = command.getReflectRequestId();
        return payments.findByReflectRequestId(requestId)
                .or(() -> payments.findByLegacyOrgIdAndSourceSystemIdAndLegacyPaymentId(
                        command.getLegacyOrgId(), command.getSourceSystemId(), command.getLegacyPaymentId()))
                .map(saved -> {
                    boolean isSameRequest = saved.getReflectRequestId().equals(requestId);
                    boolean isSameUser = saved.getUserId().equals(command.getUserId());
                    // 지자체 번호는 내용에 없으므로 따로 본다. 원본만 같은 건은 다시 참여한 지자체일 수 있어 보지 않는다(D-PAY-27)
                    boolean isReusedRequest =
                            isSameRequest && !(isSameUser && saved.getTenantId().equals(command.getTenantId()));
                    if (isReusedRequest || !saved.getContentHash().equals(contentHash)) {
                        throw new BusinessException(PaymentErrorCode.PAY_MIGRATED_PAYMENT_CONFLICT);
                    }
                    if (!isSameUser) {
                        // 다른 회원의 자료이므로 처음 건의 번호와 값을 알려 주지 않는다(E4)
                        return rejected(command, MigratedPaymentRejectReason.USER_MISMATCH);
                    }
                    return new SaveMigratedPaymentResult(
                            requestId,
                            isSameRequest ? MigratedPaymentOutcome.SAVED : MigratedPaymentOutcome.LINKED,
                            null,
                            isSameRequest ? null : saved.getReflectRequestId(),
                            mapper.toResult(saved));
                });
    }

    private static SaveMigratedPaymentResult rejected(
            SaveMigratedPaymentCommand command, MigratedPaymentRejectReason reason) {
        return new SaveMigratedPaymentResult(
                command.getReflectRequestId(), MigratedPaymentOutcome.REJECTED, reason, null, null);
    }
}
