package com.moduta.common.core.deployment;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 배포 단위를 정하는 설정.
 *
 * @param serviceName 주소, 토픽, 스키마에 쓰는 서비스 이름. 모듈의 application.yaml에 고정한다
 * @param scope 중앙인지 지역인지. 모듈의 application.yaml에 고정한다
 * @param tenantId 지자체 번호. 지역 모듈만 배포 설정이 넣는다
 * @param local 로컬 실행에서만 쓰는 값
 */
@ConfigurationProperties("moduta")
public record ModutaProperties(
        String serviceName,
        DeploymentScope scope,
        @Nullable String tenantId,
        @Nullable Local local) {

    /**
     * 로컬 실행에서만 쓰는 값.
     *
     * @param ports 서비스 주소별 로컬 포트({@code rental.region-001} → 8301)
     */
    public record Local(Map<String, Integer> ports) {}
}
