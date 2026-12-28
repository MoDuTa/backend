package com.moduta.bike.domain;

import com.moduta.common.core.deployment.DeploymentNames;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-BIK-08 이벤트와 대조 API가 같은 한 시점의 자산을 읽는다. */
@Repository
@RequiredArgsConstructor
public class BikeSnapshots {
    private final JdbcClient jdbc;
    private final DeploymentNames deployment;

    public record Version(String bikeNo, long bikeVersion) {}

    public record Reason(String reasonType, @Nullable String basisId, long appliedSeq, boolean active) {}

    public record Asset(
            String bikeNo,
            String tenantId,
            long bikeVersion,
            String operationStatus,
            @Nullable String currentPublicKey,
            @Nullable String previousPublicKey,
            @Nullable OffsetDateTime previousKeyExpiresAt,
            List<Reason> reasons) {}

    public record CenterVersion(String centerId, long centerVersion) {}

    public record Center(
            String centerId,
            String tenantId,
            String centerName,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String useStatus,
            long centerVersion) {}

    public List<Version> versions(String after, int limit) {
        return jdbc.sql("SELECT bike_no,bike_version FROM bike WHERE bike_no > ? ORDER BY bike_no LIMIT ?")
                .params(after, limit)
                .query(Version.class)
                .list();
    }

    public List<Asset> assets(List<String> numbers, OffsetDateTime now) {
        if (numbers.isEmpty()) return List.of();
        var tenant = deployment.tenantId().orElseThrow().value();
        Map<String, Asset> found = new HashMap<>();
        jdbc.sql("""
            SELECT b.bike_no,b.bike_version,b.operation_status,encode(c.public_key,'base64') AS current_key,
                encode(p.public_key,'base64') AS previous_key,p.expires_at,
                r.reason_type,r.basis_id,r.last_seq,r.reason_state
            FROM bike b
            LEFT JOIN device_binding c ON c.bike_id=b.bike_id AND c.key_state='CURRENT'
            LEFT JOIN device_binding p ON p.bike_id=b.bike_id AND p.key_state='PREVIOUS' AND p.expires_at>:now
            LEFT JOIN bike_reason r ON r.bike_id=b.bike_id
            WHERE b.bike_no IN (:numbers)
            ORDER BY b.bike_no,r.reason_type,r.basis_id
            """)
                .param("numbers", numbers)
                .param("now", now)
                .query((org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    var no = rs.getString("bike_no");
                    Asset asset = found.get(no);
                    if (asset == null) {
                        OffsetDateTime expires = rs.getObject("expires_at", OffsetDateTime.class);
                        asset = new Asset(
                                no,
                                tenant,
                                rs.getLong("bike_version"),
                                rs.getString("operation_status"),
                                rs.getString("current_key"),
                                rs.getString("previous_key"),
                                expires == null ? null : expires.withOffsetSameInstant(ZoneOffset.ofHours(9)),
                                new ArrayList<>());
                        found.put(no, asset);
                    }
                    String reason = rs.getString("reason_type");
                    if (reason != null)
                        asset.reasons()
                                .add(new Reason(
                                        reason,
                                        rs.getString("basis_id"),
                                        rs.getLong("last_seq"),
                                        "ACTIVE".equals(rs.getString("reason_state"))));
                });
        return numbers.stream().map(found::get).filter(Objects::nonNull).toList();
    }

    public List<CenterVersion> centers() {
        return jdbc.sql("SELECT center_id,center_version FROM maintenance_center ORDER BY center_id")
                .query(CenterVersion.class)
                .list();
    }

    public List<Center> details(List<String> ids) {
        if (ids.isEmpty()) return List.of();
        String tenant = deployment.tenantId().orElseThrow().value();
        Map<String, Center> found = new HashMap<>();
        jdbc.sql("""
            SELECT center_id,center_name,address,latitude,longitude,use_status,center_version
            FROM maintenance_center WHERE center_id IN (:ids)
            """)
                .param("ids", ids)
                .query((rs, n) -> new Center(
                        rs.getString("center_id"),
                        tenant,
                        rs.getString("center_name"),
                        rs.getString("address"),
                        rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"),
                        rs.getString("use_status"),
                        rs.getLong("center_version")))
                .list()
                .forEach(c -> found.put(c.centerId(), c));
        return ids.stream().map(found::get).filter(Objects::nonNull).toList();
    }
}
