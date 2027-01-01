package com.moduta.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** F-NTF-03 알림 저장 및 전송. 조회 간격과 무응답 종료 시간은 프론트 협의 전 제안값이다. */
@ConfigurationProperties("moduta.notification.web")
public record WebConnectionProperties(
        @DefaultValue("5") int pollIntervalSeconds,
        @DefaultValue("30") int idleTimeoutSeconds) {
    public WebConnectionProperties {
        if (pollIntervalSeconds <= 0 || idleTimeoutSeconds <= pollIntervalSeconds)
            throw new IllegalArgumentException("웹 팝업 조회 간격은 0초보다 길고 무응답 종료 시간보다 짧아야 합니다.");
    }
}
