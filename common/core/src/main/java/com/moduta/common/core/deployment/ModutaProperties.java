package com.moduta.common.core.deployment;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 배포 단위를 정하는 설정.
 *
 * @param serviceName 주소, 토픽, 스키마에 쓰는 서비스 이름. 모듈의 application.yaml에 고정한다
 * @param scope 중앙인지 지역인지. 모듈의 application.yaml에 고정한다
 * @param tenantId 지자체 번호. 지역 모듈만 배포 설정이 넣는다
 * @param tenants 지역 토픽을 받을 지자체 번호. 중앙 모듈만 쓰고 배포 설정이 넣는다. 지자체를 더하거나 철거하면 바꾸고 다시 띄운다(디렉터리 설계 7.1)
 * @param servicePort 배포에서 모든 서비스가 받는 포트. 내 포트와 상대 주소에 함께 쓴다(디렉터리 설계 7.7)
 * @param local 로컬 실행에서만 쓰는 값
 */
@ConfigurationProperties("moduta")
public record ModutaProperties(
        String serviceName,
        DeploymentScope scope,
        @Nullable String tenantId,
        @DefaultValue List<String> tenants,
        @DefaultValue("8080") int servicePort,
        @Nullable Local local) {

    /**
     * 로컬 실행에서만 쓰는 값.
     *
     * @param ports 서비스 주소별 로컬 포트({@code rental.region-001} → 8301)
     */
    public record Local(Map<String, Integer> ports) {}
}
