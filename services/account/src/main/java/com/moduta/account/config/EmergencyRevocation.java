package com.moduta.account.config;

import com.moduta.account.application.session.RevokeSigningSessions;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

/** F-ACC-19 서명 공개키 제공. 정상 교체와 분리한 긴급 폐기 배포 전용 설정. */
@Configuration
@ConditionalOnProperty(name = "moduta.account.signing.revoke-before")
class EmergencyRevocation {
    @Bean
    ApplicationRunner revokeSigningSessions(
            RevokeSigningSessions revoke, @Value("${moduta.account.signing.revoke-before}") Instant cutoff) {
        return args -> revoke.execute(cutoff);
    }
}
