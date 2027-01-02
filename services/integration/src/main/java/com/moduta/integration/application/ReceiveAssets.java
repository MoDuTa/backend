package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-01 승인된 저장소 어댑터가 확인한 불변 파일 묶음을 한 번만 접수한다. */
@Service
@RequiredArgsConstructor
public class ReceiveAssets {
    public record FileEntry(String kind, String name, long bytes, int rows, String sha256) {}

    public record Manifest(
            String tenantId,
            String configId,
            String legacyOrgId,
            String sourceSystemId,
            String formatVersion,
            String mappingVersion,
            String kind,
            String sourceVersion,
            String bundleId,
            OffsetDateTime expiresAt,
            List<FileEntry> files,
            @org.jspecify.annotations.Nullable String previousId,
            @org.jspecify.annotations.Nullable String correctionRef)
            implements AssetRefusals.Bundle {
        public Manifest(
                String tenantId,
                String configId,
                String legacyOrgId,
                String sourceSystemId,
                String formatVersion,
                String mappingVersion,
                String kind,
                String sourceVersion,
                String bundleId,
                OffsetDateTime expiresAt,
                List<FileEntry> files) {
            this(
                    tenantId,
                    configId,
                    legacyOrgId,
                    sourceSystemId,
                    formatVersion,
                    mappingVersion,
                    kind,
                    sourceVersion,
                    bundleId,
                    expiresAt,
                    files,
                    null,
                    null);
        }
    }

    private final AssetRefusals refusals;
    private final JdbcClient jdbc;

    public boolean waiting(Manifest m) {
        return refusals.waiting(m);
    }

    private final AssetPermission permission;
    private final BusinessNumbers numbers;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void validate(Manifest m, String region) {
        if (!region.equals(m.tenantId()) || !m.expiresAt().isAfter(OffsetDateTime.now(java.time.ZoneOffset.UTC)))
            throw new IllegalArgumentException("다른 지역 또는 만료");
        for (String id : List.of(
                m.sourceVersion(),
                m.bundleId(),
                m.legacyOrgId(),
                m.sourceSystemId(),
                m.configId(),
                m.formatVersion(),
                m.mappingVersion()))
            if (!id.matches("[a-zA-Z0-9_-]{1,40}")) throw new IllegalArgumentException("자료 구분값");
        if ((m.previousId() == null) != (m.correctionRef() == null)
                || (m.previousId() != null
                        && (!m.previousId().matches("[a-zA-Z0-9_-]{1,40}")
                                || !Objects.requireNonNull(m.correctionRef()).matches("[a-zA-Z0-9_-]{1,120}"))))
            throw new IllegalArgumentException("정정 근거");
        var needed = switch (m.kind()) {
            case "DATASET" -> Set.of("STATION", "BIKE");
            case "MAPPING", "BEACON" -> Set.of(m.kind());
            default -> throw new IllegalArgumentException("자산 종류");
        };
        var seen = new HashSet<String>();
        var names = new HashSet<String>();
        for (var f : m.files()) {
            if (!f.name().matches("[A-Za-z0-9_-]+[.]csv")
                    || !names.add(f.name())
                    || !seen.add(f.kind())
                    || f.bytes() < 1
                    || f.bytes() > 10000000
                    || f.rows() < 0
                    || (f.rows() == 0 && (m.previousId() == null || !m.kind().equals("DATASET")))
                    || !f.sha256().matches("[a-f0-9]{64}")) throw new IllegalArgumentException("파일 조건");
        }
        if (!seen.equals(needed) || m.files().stream().noneMatch(f -> f.rows() > 0))
            throw new IllegalArgumentException("파일 묶음");
    }

    public String execute(Manifest m, String location) {
        return execute(m, location, null).submissionId();
    }

    public record Receipt(String submissionId, boolean created) {}

    Receipt execute(Manifest m, String location, @org.jspecify.annotations.Nullable String noticeHash) {
        return accept(m, location, noticeHash, null);
    }

    public boolean pendingDataset(Manifest m) {
        return jdbc.sql("""
select exists(select from asset_submission a join source_config c using(config_id)
where a.legacy_org_id=? and c.source_system_id=? and a.kind='DATASET'
and a.status not in ('COMPLETE','INVALID') and not (a.status='HELD' and exists(select from asset_stage where submission_id=a.submission_id)
and not exists(select from asset_stage where submission_id=a.submission_id and status not in ('FINISHED','SKIPPED'))))
""")
                .params(m.legacyOrgId(), m.sourceSystemId())
                .query(Boolean.class)
                .single();
    }

    public void acceptPublic(Manifest m, String location, ConvertStations.Result result) {
        accept(m, location, null, result);
    }

    private Receipt accept(
            Manifest m,
            String location,
            @org.jspecify.annotations.Nullable String noticeHash,
            ConvertStations.@org.jspecify.annotations.Nullable Result conversion) {
        validate(m, permission.region());
        String hash = digest(json.writeValueAsBytes(
                m.files().stream().sorted(Comparator.comparing(FileEntry::kind)).toList()));
        String fingerprint = noticeHash != null
                ? noticeHash
                : digest(json.writeValueAsBytes(java.util.Arrays.asList(
                        hash,
                        m.configId(),
                        m.previousId(),
                        m.correctionRef(),
                        m.expiresAt().toInstant().toString())));
        long change = refusals.check(m, fingerprint);
        return Objects.requireNonNull(tx.execute(s -> {
            permission.lock(change);
            if (conversion != null) {
                if (pendingDataset(m)) throw new IllegalStateException("이전 결과 미확정");
                var keys = conversion.output().decisions().stream()
                        .filter(row -> "READY".equals(row.state()))
                        .map(row -> row.values().get("sourceStationId"))
                        .toList();
                if (jdbc.sql("""
select exists(select from asset_identity where source_system_id=? and asset_kind='STATION'
and valid_from<=clock_timestamp() and (valid_until is null or valid_until>clock_timestamp())
and legacy_asset_id in(select jsonb_array_elements_text(cast(? as jsonb))))
""")
                        .params(m.sourceSystemId(), json.writeValueAsString(keys))
                        .query(Boolean.class)
                        .single()) throw new IllegalStateException("대여소 등록 변경");
            }
            var config = jdbc.sql("""
 select config_id from source_config where config_id=? and legacy_org_id=? and source_system_id=? and data_kind=? and format_version=? and mapping_version=? and location_ref=?
 and valid_from<=clock_timestamp() and (valid_until is null or valid_until>clock_timestamp()) and clock_timestamp()<? for share
 """)
                    .params(
                            m.configId(),
                            m.legacyOrgId(),
                            m.sourceSystemId(),
                            m.kind(),
                            m.formatVersion(),
                            m.mappingVersion(),
                            location,
                            m.expiresAt())
                    .query(String.class)
                    .optional()
                    .orElseThrow(() -> new IllegalArgumentException("승인 설정 없음"));
            refusals.accepted(m, fingerprint);
            if (m.previousId() != null
                    && !jdbc.sql("""
            select exists(select 1 from asset_submission prev join source_config cfg on prev.config_id=cfg.config_id
              where prev.submission_id=? and prev.legacy_org_id=? and prev.kind=? and cfg.source_system_id=? and prev.source_version<>?)
            """)
                            .params(m.previousId(), m.legacyOrgId(), m.kind(), m.sourceSystemId(), m.sourceVersion())
                            .query(Boolean.class)
                            .single()) throw new IllegalArgumentException("정정 대상 불일치");
            if (m.files().stream().anyMatch(f -> f.rows() == 0)
                    && !jdbc.sql("""
 with recursive chain as (
 select submission_id,previous_id,status from asset_submission where submission_id=?
 union
 select a.submission_id,a.previous_id,a.status from asset_submission a join chain c on c.previous_id=a.submission_id
 )
 select exists(select from chain c join asset_stage s using(submission_id) join asset_row r using(stage_id) where r.status='SUCCESS')
 and not exists(select from chain c where c.status not in ('INVALID','COMPLETE','HELD')
 or (c.status<>'INVALID' and (
 not exists(select from asset_stage s where s.submission_id=c.submission_id)
 or exists(select from asset_stage s where s.submission_id=c.submission_id and s.status not in ('FINISHED','SKIPPED'))
 or exists(select from asset_stage s join asset_row r using(stage_id) where s.submission_id=c.submission_id and r.status not in ('SUCCESS','FAILED','NOT_REGISTERED')))))
 """).param(m.previousId()).query(Boolean.class).single())
                throw new IllegalArgumentException("이전 등록 결과 미확정");
            String id = numbers.nextUuid().toString();
            int created = jdbc.sql("""
 insert into asset_submission(submission_id,config_id,legacy_org_id,kind,bundle_id,source_version,content_hash,accepted_at,accepted_change_no,previous_id,correction_ref,notice_hash)
 values(?,?,?,?,?,?,?,clock_timestamp(),?,?,?,?) on conflict(legacy_org_id,kind,bundle_id,source_version) do nothing
 """)
                    .params(id, config, m.legacyOrgId(), m.kind(), m.bundleId(), m.sourceVersion(), hash, change)
                    .param(m.previousId())
                    .param(m.correctionRef())
                    .param(noticeHash)
                    .update();
            if (created == 0)
                return new Receipt(
                        jdbc.sql("""
 select submission_id from asset_submission where legacy_org_id=? and kind=? and bundle_id=? and source_version=? and content_hash=? and config_id=? and previous_id is not distinct from ? and correction_ref is not distinct from ? and (cast(? as varchar) is null or notice_hash=?)
 """)
                                .params(m.legacyOrgId(), m.kind(), m.bundleId(), m.sourceVersion(), hash, config)
                                .param(m.previousId())
                                .param(m.correctionRef())
                                .param(noticeHash)
                                .param(noticeHash)
                                .query(String.class)
                                .optional()
                                .orElseThrow(() -> new IllegalStateException("동일 판 내용 충돌")),
                        false);
            for (var file : m.files())
                jdbc.sql("""
 insert into asset_stage(stage_id,submission_id,kind,file_ref,file_bytes,file_hash,row_count) values(?,?,?,?,?,?,?)
 """)
                        .params(
                                numbers.nextUuid().toString(),
                                id,
                                file.kind(),
                                location + "/" + m.sourceVersion() + "/" + m.bundleId() + "/" + file.name(),
                                file.bytes(),
                                file.sha256(),
                                file.rows())
                        .update();
            if (conversion != null
                    && jdbc.sql("update conversion set submission_id=? where conversion_id=? and submission_id is null")
                                    .params(id, conversion.conversionId())
                                    .update()
                            != 1) throw new IllegalStateException("변환 연결 충돌");
            return new Receipt(id, true);
        }));
    }
}
