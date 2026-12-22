package com.moduta.common.persistence;

import com.moduta.common.core.deployment.Deployment;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ModutaProperties;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** DB 계정, Flyway, JPA의 공통 기본값을 스키마 이름에서 만든다(디렉터리 설계 4.4, 7.2). */
public final class PersistenceEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        ModutaProperties properties = Deployment.bind(environment);
        if (properties == null) {
            return;
        }
        DeploymentNames names = DeploymentNames.from(properties);

        Map<String, Object> defaults = new HashMap<>();
        defaults.put("spring.datasource.username", names.databaseUser());
        // pod마다 5개(안). 공통 API·DB 규격 5장
        defaults.put("spring.datasource.hikari.maximum-pool-size", "5");
        defaults.put("spring.jpa.open-in-view", "false");
        defaults.put("spring.jpa.hibernate.ddl-auto", "validate");
        // 업무 Pod는 테이블을 바꾸지 않는다. 배포에서는 MigrationApplication이, 로컬과 시험에서는 이 값을 켠 서비스가 바꾼다
        defaults.put("spring.flyway.enabled", "false");
        defaults.put("spring.flyway.user", names.migrationUser());
        defaults.put("spring.flyway.default-schema", names.schema());
        defaults.put("spring.flyway.schemas", names.schema());
        // 스키마는 계정과 함께 미리 만든다. 없으면 만들지 않고 실패한다
        defaults.put("spring.flyway.create-schemas", "false");
        defaults.put("spring.flyway.locations", "classpath:db/common,classpath:db/migration");
        // CREATE INDEX CONCURRENTLY가 멈추지 않게 세션 잠금을 쓴다
        defaults.put("spring.flyway.postgresql.transactional-lock", "false");
        names.tenantId().ifPresent(id -> defaults.put("spring.flyway.placeholders.tenantId", id.value()));
        environment.getPropertySources().addLast(new MapPropertySource("modutaPersistenceDefaults", defaults));
    }

    /** application.yaml을 읽은 뒤에 돈다. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }
}
