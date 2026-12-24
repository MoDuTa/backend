package com.moduta.billing.application.copy;

import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(지자체 이름). 정보 변경 번호가 클 때만 고친다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantName {

    private final TenantSnapshotRepository snapshots;

    @Transactional
    public void execute(TenantName name) {
        snapshots.saveNameIfNewer(name);
    }
}
