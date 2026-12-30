package com.moduta.billing.application.pass;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-15 이용권 사용 표시 해제(2단계). 해제도 대여 확정도 오지 않은 오래된 사용 표시를 ROOT에 한 건으로 묶어 알린다.
 *
 * <p>자동으로 풀지 않는다. 대여 중인 이용권을 풀면 환불될 수 있기 때문이다(D-BIL-28).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertStalePassUsages {

    /** 기능명세서 0.5의 오래 남은 사용 표시 기준 */
    private static final Duration STALE_AFTER = Duration.ofHours(24);

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final PassUsageRepository usages;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;

    /** 원인 번호가 날짜라 같은 날 두 번 돌아도 받는 쪽은 한 건으로 본다. */
    @Transactional
    public void execute() {
        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        Map<String, Integer> counts =
                usages.countStaleByTenant(now.minus(STALE_AFTER).atOffset(ZoneOffset.UTC));
        if (counts.isEmpty()) {
            return;
        }
        int count = counts.values().stream().mapToInt(Integer::intValue).sum();
        log.warn("해제도 확정도 오지 않은 사용 표시가 있습니다. 지자체별 {}", counts);
        String causeId = "usage-stale:" + LocalDate.ofInstant(now, KOREA);
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_USAGE_MARK_STALE,
                null,
                causeId,
                causeId,
                now.atOffset(ZoneOffset.UTC),
                Map.of("usageCount", count, "tenantIds", List.copyOf(counts.keySet()))));
    }
}
