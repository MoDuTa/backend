package com.moduta.gateway.route;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.ErrorResponse;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.limit.RequestLimits;
import com.moduta.gateway.route.GatewayRules.*;
import com.moduta.gateway.session.SessionVerifier;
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
    private final RequestLimits limits;
    private final GatewayForwarder forwarder;
    private final ObjectMapper json;

    public GatewayRouting(
            GatewayRules rules,
            Destinations destinations,
            GatewayAccess access,
            SessionVerifier verifier,
            RequestLimits limits,
            GatewayForwarder forwarder,
            ObjectMapper json) {
        routes = rules.compile();
        this.destinations = destinations;
        this.access = access;
        this.verifier = verifier;
        this.limits = limits;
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
                    boolean currentSession = rule.id().equals("RT-GWY-89");
                    if (currentSession) exchange.getResponse().getHeaders().setCacheControl(CacheControl.noStore());
                    String path = raw.substring(4);
                    int maxBytes = rule.bodyMb() * 1024 * 1024;
                    if (request.getHeaders().getContentLength() > maxBytes)
                        throw new GatewayFailure(413, "BODY_TOO_LARGE");
                    Mono<Optional<VerifiedSession>> session = rule.access() == Access.SESSION
                            ? verifier.verify(single(request, "Authorization"), requestId)
                                    .doOnNext(rule::authorize)
                                    .map(Optional::of)
                            : Mono.just(Optional.empty());
                    return session.flatMap(user -> readBody(request, maxBytes)
                            .delayUntil(bytes -> limits.check(
                                    match, user.orElse(null), single(request, "CloudFront-Viewer-Address"), bytes))
                            .flatMap(bytes -> {
                                if (currentSession) {
                                    return writeJson(exchange.getResponse(), ApiResponse.of(Map.of("isValid", true)));
                                }
                                var target = destinations.resolve(
                                        rule, path, single(request, "X-Tenant-ID"), user.orElse(null));
                                var verified = new VerifiedRequest(requestId, match, path, target, user.orElse(null));
                                return forwarder.forward(exchange, chain, verified, bytes);
                            }));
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

    private static Mono<byte[]> readBody(ServerHttpRequest request, int maxBytes) {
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
                .defaultIfEmpty(new byte[0]);
    }

    private static String single(ServerHttpRequest request, String header) {
        var values = request.getHeaders().get(header);
        return values == null || values.size() != 1 ? "" : values.getFirst();
    }

    private Mono<Void> error(ServerWebExchange exchange, GatewayFailure failure, String requestId) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(failure.getStatus()));
        if (failure.getRetryAfter() > 0)
            response.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(failure.getRetryAfter()));
        return writeJson(response, new ErrorResponse(failure.getCode(), failure.clientMessage(), requestId));
    }

    private Mono<Void> writeJson(ServerHttpResponse response, Object body) {
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var bytes = json.writeValueAsBytes(body);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
