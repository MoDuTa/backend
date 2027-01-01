package com.moduta.settlement.application.closing;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.application.port.AlertPort;
import com.moduta.settlement.application.port.AlertPort.OpsAlert;
import com.moduta.settlement.application.port.AlertPort.OpsAlertType;
import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.MonthlySettlement;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-SET-03 E2. 7일 뒤에도 확정하지 못한 월 정산을 지자체와 달마다 한 번 ROOT에 알린다. */
@Slf4j
@Component
@RequiredArgsConstructor
class OverdueAlerter {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final MonthlySettlementRepository months;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** @param today 이번 회차가 도는 날(한국 시간) */
    void alert(LocalDate today) {
        for (MonthlySettlement overdue : months.findOverdue(today)) {
            try {
                transaction.executeWithoutResult(status -> alert(overdue, today));
            } catch (RuntimeException e) {
                log.error(
                        "확정하지 못한 월 정산을 알리지 못했습니다. 다음 날 다시 알립니다. 지자체 {}, 정산월 {}",
                        overdue.tenantId(),
                        overdue.settlementMonth(),
                        e);
            }
        }
    }

    private void alert(MonthlySettlement overdue, LocalDate today) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        months.markAlertedIfOverdue(overdue.tenantId(), overdue.settlementMonth(), today, now)
                .ifPresent(alerted -> alerts.requestOpsAlert(toAlert(alerted, now)));
    }

    private OpsAlert toAlert(MonthlySettlement alerted, OffsetDateTime now) {
        String month = YearMonth.from(alerted.settlementMonth()).toString();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenantId", alerted.tenantId());
        params.put("settlementMonth", month);
        params.put("status", alerted.status().name());
        HoldReason holdReason = alerted.holdReason();
        OffsetDateTime holdStartedAt = alerted.holdStartedAt();
        if (holdReason != null && holdStartedAt != null) {
            params.put("holdReason", holdReason.name());
            params.put("holdStartedAt", holdStartedAt.atZoneSameInstant(KOREA).toOffsetDateTime());
        }
        return new OpsAlert(
                OpsAlertType.SET_UNCLOSED_OVERDUE,
                alerted.tenantId(),
                numbers.next(),
                alerted.tenantId() + ":" + month,
                now,
                params);
    }
}
