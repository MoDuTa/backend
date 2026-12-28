package com.moduta.account.application.signup;

import com.moduta.account.domain.AccountInputs;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-29 이관 회원 일괄 등록 A2. 별도 고객센터가 PASS와 원천 권리를 확인한 증빙만 받는다. */
@Service
@RequiredArgsConstructor
public class ConfirmMigrationPass {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Environment env;
    private final MigrationLinks links;
    private final MigrationMatchKeys keys;

    // 원천 명단과 분리된 읽기 전용 수신함이다. Integration의 요청으로 확인값을 받지 않는다.
    record Proof(
            String tenant,
            String request,
            String check,
            String source,
            String user,
            String receipt,
            Instant issued,
            Instant expires) {}

    @Nullable
    Proof read(String tenant, String request, String check, String source) {
        var inbox = env.getProperty("moduta.account.migration.support-inbox", "");
        var publicKey = env.getProperty("moduta.account.migration.support-public-jwk", "");
        if (inbox.isBlank() || publicKey.isBlank() || !tenant.matches("[0-9]{3}")) return null;
        String user, receipt;
        Instant issued, expires;
        try {
            var path = Path.of(inbox, tenant, AccountInputs.digest(request) + ".jwt");
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 16384) return null;
            var jwt = SignedJWT.parse(Files.readString(path).strip());
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new RSASSAVerifier(RSAKey.parse(publicKey).toRSAPublicKey()))) return null;
            var claims = jwt.getJWTClaimsSet();
            if (!"moduta-support".equals(claims.getIssuer())
                    || !claims.getAudience().contains("account-migration")
                    || !tenant.equals(claims.getStringClaim("tenantId"))
                    || !request.equals(claims.getStringClaim("accountRequestId"))
                    || !Boolean.TRUE.equals(claims.getBooleanClaim("passVerified"))
                    || !Boolean.TRUE.equals(claims.getBooleanClaim("ownershipVerified"))) return null;
            user = claims.getSubject();
            receipt = claims.getJWTID();
            if (user == null
                    || user.isBlank()
                    || receipt == null
                    || receipt.isBlank()
                    || receipt.length() > 64
                    || claims.getIssueTime() == null
                    || claims.getExpirationTime() == null) return null;
            issued = claims.getIssueTime().toInstant();
            expires = claims.getExpirationTime().toInstant();
            if (claims.getNotBeforeTime() != null
                    && clock.instant().isBefore(claims.getNotBeforeTime().toInstant())) return null;
        } catch (IOException | java.text.ParseException | com.nimbusds.jose.JOSEException e) {
            return null;
        }
        return new Proof(tenant, request, check, source, user, receipt, issued, expires);
    }

    // API-ACC-62가 묶음 키를 확보한 거래에서만 증빙을 소비한다.
    void apply(Proof proof) {
        var tenant = proof.tenant();
        var request = proof.request();
        var user = proof.user();
        var receipt = proof.receipt();
        var issued = proof.issued();
        var expires = proof.expires();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,1702))")
                .param(receipt)
                .query()
                .singleRow();
        if (!keys.alignStored(tenant, proof.check(), proof.source())) return;
        var locked = jdbc.sql("""
                SELECT r.request_id FROM migration_request r
                JOIN migration_source s USING(tenant_id,source_id)
                JOIN migration_match m USING(tenant_id,source_id,check_id)
                JOIN migration_scope b USING(tenant_id,migration_id)
                JOIN migration_agency g USING(tenant_id,legacy_org_id)
                JOIN tenant_followup f USING(tenant_id)
                JOIN citizen_profile p ON p.account_id=? AND p.phone_key=m.phone_key
                JOIN account a ON a.account_id=p.account_id
                WHERE r.tenant_id=? AND r.request_id=? AND r.check_id=? AND r.source_id=? AND r.status='HELD' AND r.hold_reason='PASS_REQUIRED'
                  AND NOT s.is_closed AND s.account_id IS NULL AND f.ended_at IS NULL AND f.is_ready_confirmed
                  AND a.status='ACTIVE' AND a.role_code='CITIZEN' AND migration_identity_result(p,m)='PASS_REQUIRED'
                  AND date_trunc('second',greatest(r.created_at,p.verified_at,a.joined_at))<=?
                  AND (g.retention_until>clock_timestamp() OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
                  AND NOT EXISTS(SELECT FROM migration_request used WHERE used.pass_receipt_id=?)
                FOR UPDATE OF a,p,s,r FOR SHARE OF f,g
                """)
                .params(user, tenant, request, proof.check(), proof.source(), Timestamp.from(issued), receipt)
                .query(String.class)
                .optional();
        var now = clock.instant();
        if (locked.isPresent() && !now.isBefore(issued) && now.isBefore(expires))
            links.complete(tenant, user, List.of(request), now, receipt);
    }
}
