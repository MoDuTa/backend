package com.moduta.common.client;

import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 서비스 사이 호출의 설정.
 *
 * @param timeout 한 번 부르고 기다리는 시간. 연결부터 응답까지다(공통 API·DB 규격 3.2의 5번)
 * @param retries 응답이 없을 때 그 자리에서 다시 부르는 횟수. {@code Idempotency-Key}가 있는 호출에만 쓴다. 시도마다 제한 시간만큼 기다리므로
 *     기본은 0이고, API 명세서가 정한 상대만 올린다
 * @param groups HTTP Interface 그룹마다 다르게 둘 값. 적지 않은 항목은 위의 값을 쓴다
 */
@ConfigurationProperties("moduta.client")
record ClientProperties(
        @DefaultValue("3s") Duration timeout,
        @DefaultValue("0") int retries,
        @DefaultValue Map<String, Group> groups) {

    ClientProperties {
        requireValid(timeout, retries);
        groups.values()
                .forEach(group -> requireValid(
                        group.timeout() == null ? timeout : group.timeout(),
                        group.retries() == null ? retries : group.retries()));
    }

    Duration timeout(String groupName) {
        Group group = groups.get(groupName);
        return group == null || group.timeout() == null ? timeout : group.timeout();
    }

    int retries(String groupName) {
        Group group = groups.get(groupName);
        return group == null || group.retries() == null ? retries : group.retries();
    }

    private static void requireValid(Duration timeout, int retries) {
        if (!timeout.isPositive() || retries < 0) {
            throw new IllegalArgumentException("제한 시간은 0보다 길고 재시도는 0 이상이어야 합니다: " + timeout + ", " + retries);
        }
    }

    record Group(@Nullable Duration timeout, @Nullable Integer retries) {}
}
