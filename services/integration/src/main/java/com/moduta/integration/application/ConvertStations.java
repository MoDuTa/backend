package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class ConvertStations {
    private final BusinessNumbers numbers;
    private final JdbcClient db;
    private final JsonMapper json;
    private final AssetPermission permission;

    public record Source(
            String config,
            String reference,
            String version,
            String bundle,
            OffsetDateTime observed,
            String regionRef,
            String mapping) {}

    public record Result(String conversionId, String status, PublicStations.Output output) {}

    @Transactional
    public Result execute(Source src, List<PublicStations.Input> inputs, Set<String> approved) {
        if (inputs.isEmpty() || src.reference.isBlank() || src.regionRef.isBlank())
            throw new IllegalArgumentException("원본 확인");
        String system = db.sql("""
 select source_system_id from source_config where config_id=? and mapping_version=? and data_kind='PUBLIC'
 and valid_from<=now() and (valid_until is null or now()<valid_until) for share
 """)
                .params(src.config, src.mapping)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("미승인 자료"));
        Map<String, String> registered = new HashMap<>();
        db.sql("""
 select legacy_asset_id,moduta_asset_id from asset_identity where source_system_id=? and asset_kind='STATION' and valid_from<=? and (valid_until is null or valid_until>?)
 """)
                .params(system, src.observed, src.observed)
                .query((r, i) -> Map.entry(r.getString(1), r.getString(2)))
                .list()
                .forEach(e -> {
                    if (registered.put(e.getKey(), e.getValue()) != null) throw new IllegalStateException("원본 연결 중복");
                });
        var output = PublicStations.convert(permission.region(), inputs, approved, registered);
        var states =
                output.decisions().stream().map(PublicStations.Decision::state).toList();
        String status = states.contains("INCOMPLETE")
                ? "INCOMPLETE"
                : states.contains("READY") ? "READY" : states.contains("REGISTERED") ? "NO_NEW" : "REFERENCE";
        String hash = ReceiveAssets.digest(output.csv().getBytes(StandardCharsets.UTF_8));
        String id = numbers.nextUuid().toString();
        int inserted = db.sql("""
 insert into conversion(conversion_id,bundle_id,source_version,config_id,source_ref,as_of,region_ref,mapping_version,status,output_hash)
 values(?,?,?,?,?,?,?,?,?,?) on conflict(config_id,source_ref,as_of,mapping_version) do nothing
 """)
                .params(
                        id,
                        src.bundle,
                        src.version,
                        src.config,
                        src.reference,
                        src.observed,
                        src.regionRef,
                        src.mapping,
                        status,
                        hash)
                .update();
        if (inserted == 0) {
            String existing = db.sql("""
 select conversion_id from conversion where config_id=? and source_ref=? and as_of=? and mapping_version=?
 and bundle_id=? and source_version=? and region_ref=? and status=? and output_hash=?
 """)
                    .params(
                            src.config,
                            src.reference,
                            src.observed,
                            src.mapping,
                            src.bundle,
                            src.version,
                            src.regionRef,
                            status,
                            hash)
                    .query(String.class)
                    .optional()
                    .orElseThrow(() -> new IllegalStateException("기존 변환 판과 불일치"));
            return new Result(existing, status, output);
        }
        for (var decision : output.decisions()) {
            String disposition = switch (decision.state()) {
                case "READY" -> "CANDIDATE";
                case "REGISTERED" -> "EXISTING";
                default -> decision.state();
            };
            db.sql("""
 insert into converted_field(field_id,conversion_id,line_no,field_name,source_ref,disposition,explanation)
 values(?,?,?,'station',?,?,?)
 """)
                    .params(
                            numbers.nextUuid().toString(),
                            id,
                            decision.row(),
                            src.reference,
                            disposition,
                            json.writeValueAsString(decision.issues()))
                    .update();
        }
        return new Result(id, status, output);
    }
}
