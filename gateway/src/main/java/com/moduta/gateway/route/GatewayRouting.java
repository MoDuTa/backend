package com.moduta.gateway.route;

import com.moduta.common.core.response.ErrorResponse;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.route.GatewayRules.*;
import com.moduta.gateway.session.*;
import com.moduta.gateway.session.VerifiedSession;
import java.util.*;
import java.util.concurrent.TimeoutException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.*;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.http.server.reactive.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.*;
import tools.jackson.databind.ObjectMapper;

/** F-GWY-01 로그인이 필요한 요청 처리, F-GWY-02 공개 요청 처리, F-GWY-03 단말 메시지 보내기 */
@Configuration
@EnableConfigurationProperties(GatewayRules.class)
public class GatewayRouting {
    private final List<Match> routes;
    private final Destinations destinations;
    private final GatewayAccess access;
    private final SessionVerifier verifier;
    private final GatewayForwarder forwarder;
    private final ObjectMapper json;

    public GatewayRouting(
            GatewayRules rules,
            Destinations destinations,
            GatewayAccess access,
            SessionVerifier verifier,
            GatewayForwarder forwarder,
            ObjectMapper json) {
        routes = rules.compile();
        this.destinations = destinations;
        this.access = access;
        this.verifier = verifier;
        this.forwarder = forwarder;
        this.json = json;
    }

    @Bean
    RouteLocator modutaRoutes(RouteLocatorBuilder builder) {
        // RouteToRequestUrlFilter(10000) 뒤에서 검증한 목적지만 Netty 라우터에 전달한다.
        return builder.routes()
                .route(
                        "moduta-api",
                        r -> r.path("/api", "/api/**")
                                .filters(f -> f.filter(this::route, 10001))
                                .uri("http://unrouted.invalid"))
                .build();
    }

    private Mono<Void> route(ServerWebExchange exchange, GatewayFilterChain chain) {
        var trace = access.start();
        String requestId = trace.id();
        var request = exchange.getRequest();
        return Mono.defer(() -> {
                    String raw = request.getURI().getRawPath();
                    var match = GatewayRules.resolve(routes, request.getMethod().name(), raw);
                    trace.matched(match);
                    Rule rule = match.rule();
                    String path = raw.substring(4);
                    int maxBytes = rule.bodyMb() * 1024 * 1024;
                    if (request.getHeaders().getContentLength() > maxBytes)
                        throw new GatewayFailure(413, "BODY_TOO_LARGE");
                    Mono<Optional<VerifiedSession>> session = rule.access() == Access.SESSION
                            ? verifier.verify(single(request, "Authorization"), requestId)
                                    .doOnNext(rule::authorize)
                                    .map(Optional::of)
                            : Mono.just(Optional.empty());
                    return session.flatMap(user -> {
                        var target =
                                destinations.resolve(rule, path, single(request, "X-Tenant-ID"), user.orElse(null));
                        return DataBufferUtils.join(request.getBody(), maxBytes)
                                .map(buffer -> {
                                    try {
                                        byte[] bytes = new byte[buffer.readableByteCount()];
                                        buffer.read(bytes);
                                        return bytes;
                                    } finally {
                                        DataBufferUtils.release(buffer);
                                    }
                                })
                                .defaultIfEmpty(new byte[0])
                                .flatMap(bytes -> forwarder.forward(
                                        exchange,
                                        chain,
                                        new VerifiedRequest(requestId, match, path, target, user.orElse(null)),
                                        bytes));
                    });
                })
                .onErrorResume(ex -> {
                    if (exchange.getResponse().isCommitted()) return Mono.error(ex);
                    if (ex instanceof GatewayFailure failure) return error(exchange, failure, requestId);
                    if (ex instanceof DataBufferLimitException)
                        return error(exchange, new GatewayFailure(413, "BODY_TOO_LARGE"), requestId);
                    if (ex instanceof TimeoutException)
                        return error(exchange, new GatewayFailure(504, "UPSTREAM_TIMEOUT"), requestId);
                    return error(exchange, new GatewayFailure(503, "UPSTREAM_UNAVAILABLE"), requestId);
                })
                .doFinally(signal -> trace.finish(exchange, signal));
    }

    private static String single(ServerHttpRequest request, String header) {
        var values = request.getHeaders().get(header);
        return values == null || values.size() != 1 ? "" : values.getFirst();
    }

    private Mono<Void> error(ServerWebExchange exchange, GatewayFailure failure, String requestId) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(failure.getStatus()));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        if (failure.getRetryAfter() > 0)
            response.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(failure.getRetryAfter()));
        String message = switch (failure.getStatus()) {
            case 401 -> "로그인 상태를 확인해 주세요.";
            case 403 -> "이 요청을 처리할 권한이 없습니다.";
            case 404 -> "요청한 대상을 찾을 수 없습니다.";
            case 410 -> "해당 지역의 운영이 종료되었습니다.";
            case 413 -> "요청 본문이 너무 큽니다.";
            case 429 -> "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.";
            case 400 -> "지자체 번호를 확인해 주세요.";
            default -> "요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.";
        };
        var bytes = json.writeValueAsBytes(new ErrorResponse(failure.getCode(), message, requestId));
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
