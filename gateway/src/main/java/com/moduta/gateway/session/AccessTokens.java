package com.moduta.gateway.session;

import static com.moduta.gateway.error.GatewayFailure.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.gateway.error.GatewayFailure;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** F-GWY-04 서명 공개키 갱신. 같은 인스턴스의 동시 갱신은 한 번만 전송한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class AccessTokens {
    private final AccountClient account;
    private final Clock clock;
    private final BusinessNumbers numbers;

    private record Key(
            RSAPublicKey value, Instant from, @Nullable Instant until) {}

    private record Snapshot(Map<String, Key> keys, Instant loaded) {}

    private volatile Snapshot current = new Snapshot(Map.of(), Instant.EPOCH);
    private final Map<String, Instant> unknown = new LinkedHashMap<>();
    private @Nullable Mono<Snapshot> pending;

    @Scheduled(fixedDelay = 300000)
    public void refreshKeys() {
        refresh(numbers.next()).subscribe(ignored -> {}, ex -> log.warn("Account 공개키 갱신 실패"));
    }

    private Snapshot decode(AccountClient.Keys response) {
        Map<String, Key> keys = new HashMap<>();
        try {
            for (var k : response.keys()) {
                if (!"RS256".equals(k.algorithm())
                        || !Set.of("CURRENT", "NEXT", "PREVIOUS").contains(k.use())) throw unavailable();
                String encoded = k.publicKey()
                        .replace("-----BEGIN PUBLIC KEY-----", "")
                        .replace("-----END PUBLIC KEY-----", "")
                        .replaceAll("\\s", "");
                var rsa = (RSAPublicKey) KeyFactory.getInstance("RSA")
                        .generatePublic(
                                new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
                if (rsa.getModulus().bitLength() < 2048
                        || keys.put(k.keyId(), new Key(rsa, k.validFrom(), k.validUntil())) != null)
                    throw unavailable();
            }
        } catch (GeneralSecurityException ex) {
            throw unavailable();
        }
        if (keys.isEmpty()) throw unavailable();
        return new Snapshot(Map.copyOf(keys), clock.instant());
    }

    private synchronized void clear() {
        pending = null;
    }

    private synchronized Mono<Snapshot> refresh(String requestId) {
        if (pending != null) return pending;
        var call = account.keys(requestId)
                .timeout(Duration.ofSeconds(1))
                .map(r -> decode(r.data()))
                .switchIfEmpty(Mono.error(unavailable()))
                .doOnNext(snapshot -> current = snapshot)
                .doFinally(signal -> clear())
                .cache();
        pending = call;
        return call;
    }

    private synchronized boolean recentlyUnknown(String kid) {
        Instant now = clock.instant();
        unknown.values().removeIf(t -> !now.isBefore(t));
        return unknown.containsKey(kid);
    }

    private synchronized void remember(String kid) {
        if (unknown.size() >= 1024) unknown.remove(unknown.keySet().iterator().next());
        unknown.put(kid, clock.instant().plusSeconds(60));
    }

    private Mono<Key> lookup(String kid, String requestId) {
        Snapshot saved = current;
        boolean fresh = clock.instant().isBefore(saved.loaded().plus(Duration.ofHours(24)));
        Key existing = saved.keys().get(kid);
        if (fresh && existing != null) return Mono.just(existing);
        if (fresh && recentlyUnknown(kid)) return Mono.error(unauthorized());
        return refresh(requestId)
                .onErrorMap(ex -> fresh ? unauthorized() : unavailable())
                .map(snapshot -> {
                    Key found = snapshot.keys().get(kid);
                    if (found == null) {
                        remember(kid);
                        throw unauthorized();
                    }
                    return found;
                });
    }

    public Mono<AccountClient.Identity> verify(String bearer, String requestId) {
        return Mono.defer(() -> {
            try {
                if (!bearer.startsWith("Bearer ") || bearer.length() > 8192) throw unauthorized();
                SignedJWT token = SignedJWT.parse(bearer.substring(7));
                var header = token.getHeader();
                String kid = header.getKeyID();
                if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())
                        || kid == null
                        || kid.isBlank()
                        || kid.length() > 128
                        || header.getCriticalParams() != null) throw unauthorized();
                return lookup(kid, requestId).map(key -> validate(token, key));
            } catch (ParseException | IllegalArgumentException e) {
                throw unauthorized();
            }
        });
    }

    private AccountClient.Identity validate(SignedJWT token, Key key) {
        try {
            Instant now = clock.instant();
            if (now.isBefore(key.from())
                    || (key.until() != null && !now.isBefore(key.until()))
                    || !token.verify(new RSASSAVerifier(key.value()))) throw unauthorized();
            var claims = token.getJWTClaimsSet();
            if (!"account".equals(claims.getIssuer())
                    || !claims.getAudience().equals(List.of("gateway"))
                    || claims.getExpirationTime() == null
                    || claims.getIssueTime() == null
                    || claims.getIssueTime().toInstant().isAfter(now)
                    || claims.getIssueTime().toInstant().isBefore(key.from())
                    || claims.getExpirationTime()
                            .toInstant()
                            .isAfter(claims.getIssueTime().toInstant().plusSeconds(1800))) throw unauthorized();
            if (!now.isBefore(claims.getExpirationTime().toInstant())) throw new GatewayFailure(401, "TOKEN_EXPIRED");
            String id = claims.getSubject(), sid = claims.getStringClaim("sessionId");
            Object version = claims.getClaim("sessionVersion");
            if (id == null
                    || sid == null
                    || !UUID.fromString(id).toString().equals(id)
                    || !UUID.fromString(sid).toString().equals(sid)
                    || !(version instanceof Long number)
                    || number < 0) throw unauthorized();
            return new AccountClient.Identity(id, sid, number);
        } catch (ParseException | JOSEException | IllegalArgumentException ex) {
            throw unauthorized();
        }
    }
}
