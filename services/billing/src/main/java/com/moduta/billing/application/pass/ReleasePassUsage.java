package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.ReleasePassUsageCommand;
import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.billing.domain.pass.PassUsage;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-15 이용권 사용 표시 해제(1단계, E1). 실패로 끝난 대여 요청의 사용 표시를 푼다.
 *
 * <p>해제가 사용 표시보다 먼저 와도 기록해 두어 늦게 온 표시를 거절한다. 대여가 이미 확정됐으면 해제를 버린다(D-BIL-29).
 */
@Service
@RequiredArgsConstructor
public class ReleasePassUsage {

    private final MemberRepository members;
    private final PassUsageRepository usages;
    private final RentalPassReader rentalPasses;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(ReleasePassUsageCommand command) {
        LogContext.businessId(command.getRentRequestId());
        PassOwner owner = rentalPasses.requireOwner(
                command.getTenantId(), List.of(command.getRentRequestId()), command.getPassId(), command.getUserId());
        members.insertIfAbsent(owner.userId());
        members.findByIdForUpdate(owner.userId());
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (usages.insertReleasedIfAbsent(command.getRentRequestId(), command.getPassId(), owner, now) == 1) {
            return;
        }
        PassUsage usage = usages.findById(command.getRentRequestId()).orElseThrow();
        if (!usage.getPassId().equals(command.getPassId())) {
            throw new UnprocessableEventException("같은 대여 요청이 다른 이용권으로 왔습니다: " + command.getRentRequestId());
        }
        usages.releaseIfMarked(command.getRentRequestId(), now);
    }
}
