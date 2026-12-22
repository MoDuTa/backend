package com.moduta.common.persistence;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import java.util.Arrays;
import java.util.stream.Stream;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 테이블 구조만 바꾸고 끝나는 실행 모드. 배포에서 업무 Pod를 바꾸기 전에 Job으로 한 번 돌린다(디렉터리 설계 4.4).
 *
 * <p>서비스와 같은 이미지에서 이 클래스를 main으로 실행한다. 서비스의 빈은 만들지 않으므로 내부 토큰, Kafka, 실행 계정의 비밀번호가 필요 없다.
 * 실패하거나 Flyway가 실행되지 않으면 예외로 끝나 종료 코드가 0이 아니다.
 *
 * <p>받는 값: {@code SPRING_FLYWAY_URL}, {@code SPRING_FLYWAY_PASSWORD}, 지역 서비스는 {@code MODUTA_TENANT_ID}.
 */
@ImportAutoConfiguration({
    DeploymentAutoConfiguration.class,
    PersistenceAutoConfiguration.class,
    FlywayAutoConfiguration.class
})
public class MigrationApplication {

    public static void main(String[] args) {
        // 업무 Pod의 기본값(Flyway 끔)보다 앞서도록 실행 인자로 켠다
        String[] arguments = Stream.concat(Stream.of("--spring.flyway.enabled=true"), Arrays.stream(args))
                .toArray(String[]::new);
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MigrationApplication.class)
                .web(WebApplicationType.NONE)
                .run(arguments)) {
            // 접속 주소가 없으면 Flyway 자동 구성이 조용히 빠진다. 적용하지 않았는데 성공으로 끝나지 않게 한다
            if (context.getBeanProvider(FlywayMigrationInitializer.class).getIfAvailable() == null) {
                throw new IllegalStateException("Flyway가 실행되지 않았습니다. SPRING_FLYWAY_URL을 확인하세요");
            }
        }
    }
}
