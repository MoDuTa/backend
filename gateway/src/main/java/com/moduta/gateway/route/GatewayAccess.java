package com.moduta.gateway.route;

import com.moduta.common.core.number.BusinessNumbers;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.SignalType;

/** F-GWY-01~03 접근 기록(D-GWY-26). 실제 식별자·쿼리·헤더 대신 등록된 경로 패턴만 기록한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class GatewayAccess {
    private final MeterRegistry registry;
    private final BusinessNumbers numbers;

    Trace start() {
        return new Trace(numbers.next());
    }

    final class Trace {
        private final String id;
        private final long started = System.nanoTime();
        private String rule = "UNMATCHED", path = "UNMATCHED";

        Trace(String id) {
            this.id = id;
        }

        String id() {
            return id;
        }

        void matched(GatewayRules.Match match) {
            rule = match.rule().id();
            path = match.pattern().getPatternString();
        }

        void finish(ServerWebExchange exchange, SignalType signal) {
            long elapsed = System.nanoTime() - started;
            var code = exchange.getResponse().getStatusCode();
            int status = code == null ? (signal == SignalType.CANCEL ? 499 : 500) : code.value();
            registry.timer("moduta.gateway.requests", "rule", rule, "path", path, "status", String.valueOf(status))
                    .record(elapsed, TimeUnit.NANOSECONDS);
            log.info(
                    "requestId={} method={} path={} rule={} status={} elapsedMs={}",
                    id,
                    exchange.getRequest().getMethod(),
                    path,
                    rule,
                    status,
                    TimeUnit.NANOSECONDS.toMillis(elapsed));
        }
    }
}
