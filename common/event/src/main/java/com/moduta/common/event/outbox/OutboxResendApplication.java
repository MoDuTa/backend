package com.moduta.common.event.outbox;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.persistence.PersistenceAutoConfiguration;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 아웃박스의 이벤트를 다시 보낼 줄로 바꾸고 끝나는 실행 모드. 원인을 고친 뒤 서비스와 같은 이미지로 한 번 돌린다(디렉터리 설계 4.12). 보내는 것은 떠 있는 서비스의 발송기가 한다.
 *
 * <pre>{@code
 * java -cp "BOOT-INF/classes:BOOT-INF/lib/*" com.moduta.common.event.outbox.OutboxResendApplication --all-failed
 * }</pre>
 *
 * <p>{@code --all-failed}는 보내지 못한 것 모두, {@code --event-id=번호}(여러 번 쓸 수 있음)는 그 이벤트만이다. 번호로 고르면 이미 보낸 것도 다시 보낸다.
 * 하나라도 다시 보낼 수 없으면 아무것도 바꾸지 않고 실패로 끝난다.
 *
 * <p>받는 값: {@code SPRING_DATASOURCE_URL}, {@code SPRING_DATASOURCE_PASSWORD}(실행 계정), 지역 서비스는 {@code MODUTA_TENANT_ID}. Kafka에는
 * 붙지 않는다.
 */
@SpringBootConfiguration(proxyBeanMethods = false)
@ImportAutoConfiguration({
    DeploymentAutoConfiguration.class,
    PersistenceAutoConfiguration.class,
    DataSourceAutoConfiguration.class,
    JdbcTemplateAutoConfiguration.class,
    JdbcClientAutoConfiguration.class
})
public class OutboxResendApplication {

    private static final Logger log = LoggerFactory.getLogger(OutboxResendApplication.class);

    public static void main(String[] args) {
        new SpringApplicationBuilder(OutboxResendApplication.class)
                .web(WebApplicationType.NONE)
                .run(args)
                .close();
    }

    @Bean
    ApplicationRunner reopenEvents(JdbcClient jdbc, DataSource dataSource, Clock clock) {
        OutboxStore store = new OutboxStore(jdbc);
        return arguments -> {
            // 잘못 적은 인자로 전부 다시 보내지 않게, DB를 바꾸기 전에 모두 확인한다
            List<UUID> eventIds = eventIds(arguments);
            if (eventIds.isEmpty()) {
                log.info("보내지 못한 이벤트를 다시 보냅니다: {}건", store.reopenFailed(clock.instant()));
                return;
            }
            // 하나라도 다시 보낼 수 없으면 모두 되돌린다
            new TransactionTemplate(new JdbcTransactionManager(dataSource)).executeWithoutResult(status -> {
                List<UUID> refused = eventIds.stream()
                        .filter(eventId -> !store.reopen(eventId, clock.instant()))
                        .toList();
                if (!refused.isEmpty()) {
                    throw new IllegalStateException("아무것도 바꾸지 않았습니다. 이미 보내기를 기다리거나 아웃박스에 없는 이벤트입니다: " + refused);
                }
            });
            log.info("이벤트를 다시 보냅니다: {}건", eventIds.size());
        };
    }

    /** 다시 보낼 이벤트 번호. {@code --all-failed}면 비어 있다. */
    private static List<UUID> eventIds(ApplicationArguments arguments) {
        List<String> all = arguments.getOptionValues("all-failed");
        List<String> ids = arguments.getOptionValues("event-id");
        boolean isAll = all != null && all.isEmpty() && ids == null;
        boolean isSelected = all == null && ids != null && !ids.isEmpty();
        if (isAll == isSelected || !arguments.getNonOptionArgs().isEmpty()) {
            throw new IllegalArgumentException("값 없는 --all-failed나 --event-id=이벤트 번호 가운데 하나만 적어야 합니다");
        }
        return ids == null
                ? List.of()
                : ids.stream().map(UUID::fromString).distinct().toList();
    }
}
