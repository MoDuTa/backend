package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.application.session.dto.*;
import com.moduta.account.application.session.mapper.SessionResultMapper;
import com.moduta.account.config.SigningProperties;
import com.moduta.account.config.SigningProperties.Use;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** F-ACC-19 서명 공개키 제공. 배포된 키 목록에 없는 키는 서명에 쓰지 않는다. */
@Component
@EnableConfigurationProperties(SigningProperties.class)
public final class SigningKeys {
    public record Key(
            String keyId,
            String algorithm,
            String publicKey,
            Use use,
            Instant validFrom,
            @Nullable Instant validUntil) {}

    private final SessionResultMapper mapper;

    private final Clock clock;
    private final List<Key> keys;
    private final @Nullable RSAPrivateCrtKey signingKey;

    public SigningKeys(SigningProperties config, Clock clock, SessionResultMapper mapper) {
        this.mapper = mapper;
        this.clock = clock;
        if (config.keys() == null || config.keys().isEmpty()) {
            keys = List.of();
            signingKey = null;
            return;
        }
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            var privateKey = (RSAPrivateCrtKey)
                    factory.generatePrivate(new PKCS8EncodedKeySpec(decode(config.privateKey(), "PRIVATE")));
            Set<String> ids = new HashSet<>();
            List<Key> list = new ArrayList<>();
            for (var spec : config.keys()) {
                var pub = (RSAPublicKey)
                        factory.generatePublic(new X509EncodedKeySpec(decode(spec.publicKey(), "PUBLIC")));
                if (spec.keyId().isBlank()
                        || !ids.add(spec.keyId())
                        || pub.getModulus().bitLength() < 2048
                        || (spec.use() == Use.CURRENT
                                && (!privateKey.getModulus().equals(pub.getModulus())
                                        || !privateKey.getPublicExponent().equals(pub.getPublicExponent())))) {
                    throw new IllegalStateException("서명 키 설정 불일치");
                }
                String pem = "-----BEGIN PUBLIC KEY-----\n"
                        + Base64.getEncoder().encodeToString(pub.getEncoded()) + "\n-----END PUBLIC KEY-----";
                list.add(new Key(spec.keyId(), "RS256", pem, spec.use(), spec.validFrom(), spec.validUntil()));
            }
            if (list.stream().filter(k -> k.use() == Use.CURRENT).count() != 1)
                throw new IllegalStateException("현재 키는 하나여야 합니다.");
            keys = List.copyOf(list);
            signingKey = privateKey;
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("서명 키 설정 오류");
        }
    }

    private static byte[] decode(String pem, String kind) {
        return Base64.getDecoder()
                .decode(pem.replace("-----BEGIN " + kind + " KEY-----", "")
                        .replace("-----END " + kind + " KEY-----", "")
                        .replaceAll("\\s", ""));
    }

    // 한 배포 안의 CURRENT 키는 생성 시 검증한 하나뿐이다. 서명 뒤 DB 작업 중에도 만료될 수 있다.
    boolean currentValid() {
        var now = clock.instant();
        return signingKey != null
                && keys.stream()
                        .anyMatch(k -> k.use() == Use.CURRENT
                                && !now.isBefore(k.validFrom())
                                && (k.validUntil() == null || now.isBefore(k.validUntil())));
    }

    public SigningKeysResult execute() {
        Instant now = clock.instant();
        List<Key> visible = keys.stream()
                .filter(k -> k.validUntil() == null || now.isBefore(k.validUntil()))
                .toList();
        if (visible.stream().noneMatch(k -> k.use() == Use.CURRENT && !now.isBefore(k.validFrom())))
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        return SigningKeysResult.builder()
                .keys(visible.stream().map(mapper::toResult).toList())
                .issuedAt(now)
                .build();
    }

    record Access(
            String accountId,
            String sessionId,
            long version,
            @Nullable Instant accessExpiresAt) {}

    Optional<Access> verify(String token, Instant checkedAt) {
        if (token.length() > 8192) return Optional.empty();
        try {
            var jwt = SignedJWT.parse(token);
            var header = jwt.getHeader();
            Instant now = clock.instant();
            if (!JWSAlgorithm.RS256.equals(header.getAlgorithm()) || !JOSEObjectType.JWT.equals(header.getType()))
                return Optional.empty();
            var selected = keys.stream()
                    .filter(k -> k.keyId().equals(header.getKeyID())
                            && k.use() != Use.NEXT
                            && !now.isBefore(k.validFrom())
                            && (k.validUntil() == null || now.isBefore(k.validUntil())))
                    .findFirst();
            if (selected.isEmpty()) return Optional.empty();
            var pub = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(decode(selected.get().publicKey(), "PUBLIC")));
            if (!jwt.verify(new com.nimbusds.jose.crypto.RSASSAVerifier(pub))) return Optional.empty();
            var claims = jwt.getJWTClaimsSet();
            if (!"account".equals(claims.getIssuer())
                    || !claims.getAudience().contains("gateway")
                    || claims.getIssueTime() == null
                    || claims.getIssueTime().toInstant().isAfter(checkedAt)
                    || claims.getExpirationTime() == null
                    || !checkedAt.isBefore(claims.getExpirationTime().toInstant())
                    || claims.getSubject() == null
                    || claims.getStringClaim("sessionId") == null
                    || claims.getLongClaim("sessionVersion") == null) return Optional.empty();
            return Optional.of(new Access(
                    claims.getSubject(),
                    claims.getStringClaim("sessionId"),
                    claims.getLongClaim("sessionVersion"),
                    claims.getExpirationTime().toInstant()));
        } catch (java.text.ParseException | GeneralSecurityException | JOSEException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    String sign(String accountId, String sessionId, long version, Instant now, Instant expiry) {
        if (!currentValid()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        Key current =
                keys.stream().filter(k -> k.use() == Use.CURRENT).findFirst().orElseThrow();
        if (signingKey == null || now.isBefore(current.validFrom())) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .type(JOSEObjectType.JWT)
                        .keyID(current.keyId())
                        .build(),
                new JWTClaimsSet.Builder()
                        .issuer("account")
                        .audience("gateway")
                        .subject(accountId)
                        .claim("sessionId", sessionId)
                        .claim("sessionVersion", version)
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(expiry))
                        .build());
        try {
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }
}
