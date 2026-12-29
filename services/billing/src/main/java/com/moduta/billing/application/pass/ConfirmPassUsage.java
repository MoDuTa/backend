package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-16 대여 확정과 이용권 유효기간 시작. 확정된 대여를 유효 사용으로 한 번 남긴다. 해제된 요청도 확정이 이긴다(E1). */
@Service
@RequiredArgsConstructor
public class ConfirmPassUsage {

    private final MemberRepository members;
    private final RentalPassReader rentalPasses;
    private final PassRideRecorder rides;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(ConfirmPassUsageCommand command) {
        LogContext.businessId(command.getRentalId());
        PassOwner owner = rentalPasses.requireOwner(
                command.getTenantId(),
                List.of(command.getRentalId(), command.getRentRequestId()),
                command.getPassId(),
                command.getUserId());
        members.insertIfAbsent(owner.userId());
        members.findByIdForUpdate(owner.userId());
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        rides.recordUsed(
                new PassRideRecorder.Ride(
                        command.getRentRequestId(),
                        command.getRentalId(),
                        command.getPassId(),
                        owner,
                        command.getStartedAt()),
                now);
    }
}
