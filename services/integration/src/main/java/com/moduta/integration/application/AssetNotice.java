package com.moduta.integration.application;

import com.moduta.common.core.error.*;
import com.moduta.integration.application.ReceiveAssets.*;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ITG-01 자산 완료 목록 최초 통지와 응답 유실 복구. */
@Service
@RequiredArgsConstructor
public class AssetNotice {
    public record Notice(
            String tenantId,
            String legacyOrgId,
            String kind,
            String bundleId,
            String sourceVersion,
            String manifestKey,
            String manifestSha256,
            OffsetDateTime expiresAt)
            implements AssetRefusals.Bundle {}

    public interface Store {
        Manifest read(String key, String sha256) throws java.io.IOException;
    }

    @Getter
    @RequiredArgsConstructor
    public enum Failure implements ErrorCode {
        ITG_INVALID_INPUT(400, "목록과 통지 내용을 확인해 주세요."),
        ITG_UNAUTHENTICATED_SERVICE(401, "내부 서비스 인증을 확인해 주세요."),
        ITG_CALLER_DENIED(403, "호출 주체 또는 대상 지자체를 확인해 주세요."),
        ITG_NOTICE_CONFLICT(409, "같은 판의 통지 내용이 다릅니다."),
        ITG_STATE_BLOCKED(409, "현재 지자체 상태에서는 이 업무를 처리할 수 없습니다."),
        ITG_STATE_UNAVAILABLE(503, "지자체 상태를 확인하지 못했습니다."),
        ITG_UNAVAILABLE(503, "현재 접수 가능 여부를 확인할 수 없습니다.");
        private final int status;
        private final String message;
    }

    private final AssetPermission permission;
    private final ReceiveAssets assets;
    private final AssetRefusals refusals;
    private final JdbcClient jdbc;
    private final org.springframework.beans.factory.ObjectProvider<Store> stores;

    public Receipt execute(Notice n) {
        if (!permission.region().equals(n.tenantId())) throw new BusinessException(Failure.ITG_CALLER_DENIED);
        for (String code : Arrays.asList(n.legacyOrgId(), n.bundleId(), n.sourceVersion()))
            if (code == null || !code.matches("[a-zA-Z0-9_-]{1,40}"))
                throw new BusinessException(Failure.ITG_INVALID_INPUT);
        if (n.kind() == null
                || !Set.of("DATASET", "MAPPING", "BEACON").contains(n.kind())
                || n.expiresAt() == null
                || n.manifestSha256() == null
                || !n.manifestSha256().matches("[a-f0-9]{64}")) throw new BusinessException(Failure.ITG_INVALID_INPUT);
        String prefix = n.tenantId() + "/assets/" + n.kind().toLowerCase(Locale.ROOT) + "/" + n.legacyOrgId();
        String key = prefix + "/" + n.sourceVersion() + "/" + n.bundleId() + "/manifest.json";
        if (!key.equals(n.manifestKey())) throw new BusinessException(Failure.ITG_INVALID_INPUT);
        String hash = ReceiveAssets.digest(
                (key + "|" + n.manifestSha256() + "|" + n.expiresAt().toInstant())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var prior = jdbc.sql(
                        "select submission_id,notice_hash from asset_submission where legacy_org_id=? and kind=? and bundle_id=? and source_version=? and notice_hash is not null")
                .params(n.legacyOrgId(), n.kind(), n.bundleId(), n.sourceVersion())
                .query((rs, i) -> {
                    if (!hash.equals(rs.getString(2))) throw new BusinessException(Failure.ITG_NOTICE_CONFLICT);
                    return new Receipt(rs.getString(1), false);
                })
                .optional();
        if (prior.isPresent()) return prior.get();
        if (refusals.conflicts(n, hash)) throw new BusinessException(Failure.ITG_NOTICE_CONFLICT);
        if (!n.expiresAt().toInstant().isAfter(java.time.Instant.now()))
            throw new BusinessException(Failure.ITG_INVALID_INPUT);
        Store store = stores.getIfAvailable();
        if (store == null) throw new BusinessException(Failure.ITG_UNAVAILABLE);
        try {
            Manifest m = store.read(key, n.manifestSha256());
            if (!n.tenantId().equals(m.tenantId())
                    || !n.legacyOrgId().equals(m.legacyOrgId())
                    || !n.kind().equals(m.kind())
                    || !n.bundleId().equals(m.bundleId())
                    || !n.sourceVersion().equals(m.sourceVersion())
                    || !n.expiresAt().isEqual(m.expiresAt())) throw new BusinessException(Failure.ITG_INVALID_INPUT);
            return assets.execute(m, prefix, hash);
        } catch (AssetRefusals.RegistrationBlocked e) {
            throw new BusinessException(Failure.ITG_STATE_BLOCKED);
        } catch (RemoteCallException | org.springframework.web.client.RestClientException e) {
            throw new BusinessException(Failure.ITG_STATE_UNAVAILABLE);
        } catch (java.io.IOException e) {
            throw new BusinessException(Failure.ITG_UNAVAILABLE);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(Failure.ITG_INVALID_INPUT);
        } catch (IllegalStateException e) {
            if ("동일 판 내용 충돌".equals(e.getMessage())) throw new BusinessException(Failure.ITG_NOTICE_CONFLICT);
            throw new BusinessException(Failure.ITG_STATE_UNAVAILABLE);
        }
    }
}
