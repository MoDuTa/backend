package com.moduta.prediction.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * AI팀 예측 API의 주소와 인증(API 명세서 3.3).
 *
 * @param baseUrl 모든 지역이 함께 쓰는 AI 서버의 주소
 * @param token 지자체마다 하나인 AI 전용 토큰. Vault에 두고 배포할 때 환경 변수로 받는다. 우리 내부 토큰을 넣지 않는다(D-PRD-32)
 * @param timeout 예측 API를 한 번 부를 때 기다리는 시간
 * @param readyTimeout 준비 상태를 물을 때 기다리는 시간
 */
@ConfigurationProperties("moduta.ai")
public record AiProperties(
        @DefaultValue("http://ai-inference.ai.svc.cluster.local:8000")
        String baseUrl,

        @DefaultValue("") String token,
        @DefaultValue("30s") Duration timeout,
        @DefaultValue("3s") Duration readyTimeout) {

    /** 설정을 통째로 찍는 로그에 토큰이 남지 않게 한다. */
    @Override
    public String toString() {
        return "AiProperties[baseUrl=" + baseUrl + ", timeout=" + timeout + ", readyTimeout=" + readyTimeout + "]";
    }
}
