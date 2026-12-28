package com.moduta.account.infra.migration;

import com.moduta.account.domain.AccountInputs;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.ParseException;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** F-ACC-29 이관 회원 일괄 등록 A2. 고객센터 수신함에서 서명과 유효기간을 확인한 증빙만 전달한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MigrationPassInbox {
    private final Environment env;
    private final Clock clock;

    public record Proof(String tenant, String request, String user, String receipt, Instant issued, Instant expires) {}

    public List<String> tenants() {
        var root = env.getProperty("moduta.account.migration.support-inbox", "");
        if (root.isBlank()
                || env.getProperty("moduta.account.migration.support-public-jwk", "")
                        .isBlank()) return List.of();
        try (var dirs = Files.list(Path.of(root))) {
            return dirs.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString())
                    .filter(t -> t.matches("[0-9]{3}"))
                    .sorted()
                    .toList();
        } catch (IOException | java.io.UncheckedIOException e) {
            log.warn("고객센터 증빙 수신함을 열지 못했습니다.");
            return List.of();
        }
    }

    public List<Proof> proofs(String tenant) {
        var root = env.getProperty("moduta.account.migration.support-inbox", "");
        var key = env.getProperty("moduta.account.migration.support-public-jwk", "");
        if (root.isBlank() || key.isBlank() || !tenant.matches("[0-9]{3}")) return List.of();
        var dir = Path.of(root, tenant);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (var files = Files.list(dir)) {
            var verifier = new RSASSAVerifier(RSAKey.parse(key).toRSAPublicKey());
            return files.filter(p -> p.getFileName().toString().endsWith(".jwt"))
                    .map(p -> read(tenant, p, verifier))
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(Proof::user)
                            .thenComparing(Proof::receipt)
                            .thenComparing(Proof::request))
                    .toList();
        } catch (IOException
                | java.io.UncheckedIOException
                | ParseException
                | JOSEException
                | IllegalArgumentException e) {
            log.warn("고객센터 증빙 목록 또는 검증 키를 읽지 못했습니다. tenant={}", tenant);
            return List.of();
        }
    }

    private @Nullable Proof read(String tenant, Path path, RSASSAVerifier verifier) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(16385);
            if (bytes.length > 16384) return null;
            var jwt = SignedJWT.parse(new String(bytes, StandardCharsets.UTF_8).strip());
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) return null;
            var claims = jwt.getJWTClaimsSet();
            var request = claims.getStringClaim("accountRequestId");
            if (!"moduta-support".equals(claims.getIssuer())
                    || !claims.getAudience().contains("account-migration")
                    || !tenant.equals(claims.getStringClaim("tenantId"))
                    || request == null
                    || request.isBlank()
                    || request.length() > 40
                    || !path.getFileName().toString().equals(AccountInputs.digest(request) + ".jwt")
                    || !Boolean.TRUE.equals(claims.getBooleanClaim("passVerified"))
                    || !Boolean.TRUE.equals(claims.getBooleanClaim("ownershipVerified"))) return null;
            var user = claims.getSubject();
            var receipt = claims.getJWTID();
            if (user == null
                    || user.isBlank()
                    || receipt == null
                    || receipt.isBlank()
                    || receipt.length() > 64
                    || claims.getIssueTime() == null
                    || claims.getExpirationTime() == null) return null;
            var issued = claims.getIssueTime().toInstant();
            var expires = claims.getExpirationTime().toInstant();
            var now = clock.instant();
            if (now.isBefore(issued)
                    || !now.isBefore(expires)
                    || (claims.getNotBeforeTime() != null
                            && now.isBefore(claims.getNotBeforeTime().toInstant()))) return null;
            return new Proof(tenant, request, user, receipt, issued, expires);
        } catch (IOException | ParseException | JOSEException | IllegalArgumentException e) {
            log.warn("고객센터 증빙 한 건을 읽거나 검증하지 못했습니다. tenant={}", tenant);
            return null;
        }
    }
}
