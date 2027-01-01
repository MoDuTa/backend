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

    public record Snapshot(String bundle, Result result) {}

    public Snapshot find(String id) {
        return db.sql("""
select c.bundle_id,c.status,f.converted_value from conversion c join converted_field f using(conversion_id)
where c.conversion_id=? and f.field_name='conversionSnapshot'
""")
                .param(id)
                .query((r, i) -> new Snapshot(
                        r.getString(1),
                        new Result(id, r.getString(2), json.readValue(r.getString(3), PublicStations.Output.class))))
                .single();
    }

    public record Result(String conversionId, String status, PublicStations.Output output) {}

    @Transactional
    public Result execute(Source src, List<PublicStations.Input> inputs, Set<String> approved) {
        permission.lock(db.sql("select change_no from tenant_state where singleton_id=1 for update")
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("지자체 등록 허용 확인 필요")));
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
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(src.reference)
                .query((r, i) -> true)
                .single();
        String inputHash = ReceiveAssets.digest(json.writeValueAsBytes(inputs.stream()
                .map(row -> new PublicStations.Input(
                        row.agency(),
                        row.source(),
                        new TreeMap<>(row.original()),
                        new TreeMap<>(row.confirmed()),
                        row.referenceOnly()))
                .toList()));
        var previous = db.sql("""
select c.conversion_id,c.status,f.converted_value,f.explanation::jsonb->>'inputHash' from conversion c join converted_field f using(conversion_id)
where c.config_id=? and c.source_ref=? and c.as_of=? and c.mapping_version=? and c.bundle_id=? and c.source_version=? and c.region_ref=? and f.field_name='conversionSnapshot'
""")
                .params(src.config, src.reference, src.observed, src.mapping, src.bundle, src.version, src.regionRef)
                .query((r, i) -> {
                    if (r.getString(4) != null && !inputHash.equals(r.getString(4)))
                        throw new IllegalArgumentException("원본 판 불일치");
                    return new Result(
                            r.getString(1),
                            r.getString(2),
                            json.readValue(r.getString(3), PublicStations.Output.class));
                })
                .optional();
        if (previous.isPresent()) return previous.get();
        Map<String, String> registered = new HashMap<>();
        db.sql("""
 select legacy_asset_id,moduta_asset_id from asset_identity where source_system_id=? and asset_kind='STATION' and valid_from<=now() and (valid_until is null or valid_until>now())
 """)
                .param(system)
                .query((r, i) -> Map.entry(r.getString(1), r.getString(2)))
                .list()
                .forEach(e -> {
                    registered.merge(e.getKey(), e.getValue(), (a, b) -> "");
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
            var fields = new TreeSet<>(decision.values().keySet());
            fields.addAll(decision.original().keySet());
            if (fields.isEmpty()) fields.add("station");
            if (decision.row() == 1) fields.add("conversionSnapshot");
            if (decision.state().equals("READY")) fields.add("stationNo");
            for (String field : fields) {
                String original = decision.original().get(field),
                        value = decision.values().get(field);
                String ref = src.reference;
                if (field.equals("conversionSnapshot")) value = json.writeValueAsString(output);
                else if (field.equals("stationNo")) {
                    original = decision.original()
                            .getOrDefault(permission.region().equals("001") ? "stationName" : "sourceStationId", "");
                    var match = java.util.regex.Pattern.compile("^0*([1-9][0-9]*)\\s*\\.")
                            .matcher(original);
                    value = permission.region().equals("002") ? original : match.find() ? match.group(1) : null;
                } else if ((original == null || original.isBlank()) && value != null) ref = src.regionRef;
                db.sql("""
insert into converted_field(field_id,conversion_id,line_no,field_name,source_ref,source_value,converted_value,disposition,explanation)
values(?,?,?,?,?,?,?,?,?)
""")
                        .param(numbers.nextUuid().toString())
                        .param(id)
                        .param(decision.row())
                        .param(field)
                        .param(ref)
                        .param(original)
                        .param(value)
                        .param(disposition)
                        .param(json.writeValueAsString(Map.of(
                                "mappingVersion", src.mapping, "issues", decision.issues(), "inputHash", inputHash)))
                        .update();
            }
        }
        return new Result(id, status, output);
    }
}
