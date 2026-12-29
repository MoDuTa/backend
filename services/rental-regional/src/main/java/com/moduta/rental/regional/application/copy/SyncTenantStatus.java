package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.application.copy.dto.SyncTenantStatusCommand;
import com.moduta.rental.regional.application.port.TenantPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-26 사본 갱신·대조(4단계). 종료 적용 확정을 아직 받지 못한 채 정리 확인을 받았으면 지자체 상태를 바로 tenant와 맞춘다.
 *
 * <p>정리 확인에 답한 뒤에 따로 부른다. tenant는 하루에 한 번 물으므로 다시 묻는 간격을 두지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncTenantStatus {

    private final TenantPort tenantPort;
    private final ApplyTenantStatus applyTenantStatus;

    /** tenant가 응답하지 않으면 지금 사본을 그대로 둔다. 하루 한 번 대조나 다음 정리 확인이 맞춘다. */
    public void execute(SyncTenantStatusCommand command) {
        try {
            applyTenantStatus.execute(tenantPort.getStatus(null));
        } catch (RuntimeException e) {
            log.warn("정리 확인에 쓸 지자체 상태를 tenant에서 받지 못했습니다: 종료 확정 번호 {}", command.endAppliedNo(), e);
        }
    }
}
