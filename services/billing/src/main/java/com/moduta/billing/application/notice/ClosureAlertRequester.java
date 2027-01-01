package com.moduta.billing.application.notice;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatus;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 운영 중지·종료를 이용권 보유자에게 알린다(EV-BIL-03, D-BIL-13·20). 보유자 알림 작업과 발급 뒤 알림이 같은 원인 번호와 내용을 쓴다.
 *
 * <p>{@code closure_notice_sent}에 그 회원을 새로 넣은 트랜잭션에서만 부른다.
 */
@Component
@RequiredArgsConstructor
public class ClosureAlertRequester {

    private final AlertPort alerts;

    /** @param stopped 운영 중지나 종료가 적용된 현재 상태 */
    public void request(
            TenantSnapshot tenant,
            AppliedTenantStatus<Boolean> stopped,
            String userId,
            String passId,
            OffsetDateTime occurredAt) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenantName", tenant.name());
        params.put("passId", passId);
        alerts.requestUserAlert(new UserAlert(
                typeOf(stopped),
                userId,
                tenant.tenantId(),
                "%s:%d:%s".formatted(tenant.tenantId(), stopped.appliedNo(), userId),
                passId,
                occurredAt,
                params));
    }

    /** 업무 발생 시각부터 보낼 수 있는 기간 */
    static Duration validityOf(AppliedTenantStatus<Boolean> stopped) {
        return typeOf(stopped).getValidity();
    }

    private static UserAlertType typeOf(AppliedTenantStatus<Boolean> stopped) {
        return stopped.status() == TenantStatus.PAUSED
                ? UserAlertType.BIL_TENANT_PAUSED
                : UserAlertType.BIL_TENANT_ENDED;
    }
}
