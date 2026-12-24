package com.moduta.gateway.route;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR;

import com.moduta.gateway.header.TrustedHeaders;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.*;
import org.springframework.http.server.reactive.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.*;

/** F-GWY-01 인증 요청 및 F-GWY-02 공개 요청. 검증된 목적지로 요청을 전달한다. */
@Component
public class GatewayForwarder {
    private final String token;

    public GatewayForwarder(@Value("${moduta.internal.token:}") String token) {
        this.token = token;
    }

    Mono<Void> forward(ServerWebExchange exchange, GatewayFilterChain chain, VerifiedRequest verified, byte[] bytes) {
        var path = verified.path();
        var target = verified.target();
        String query = exchange.getRequest().getURI().getRawQuery();
        URI uri = URI.create(target.baseUrl() + path + (query == null ? "" : "?" + query));
        exchange.getAttributes().put(GATEWAY_REQUEST_URL_ATTR, uri);
        ServerHttpRequest upstream = exchange.getRequest()
                .mutate()
                .uri(uri)
                .headers(h -> {
                    TrustedHeaders.replace(h, verified, token);
                    h.setContentLength(bytes.length);
                })
                .build();
        var replay = new ServerHttpRequestDecorator(upstream) {
            @Override
            public Flux<DataBuffer> getBody() {
                return bytes.length == 0
                        ? Flux.empty()
                        : Flux.just(exchange.getResponse().bufferFactory().wrap(bytes));
            }
        };

        return chain.filter(exchange.mutate().request(replay).build())
                .timeout(Duration.ofSeconds(verified.match().rule().timeoutSeconds()));
    }
}
