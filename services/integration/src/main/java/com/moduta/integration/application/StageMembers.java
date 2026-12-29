package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-07·08 게시 기록과 파일 해시를 확인한 수집 어댑터가 전달하는 표준 행을 대조한다. */
@Service
@RequiredArgsConstructor
public class StageMembers {
    private final JdbcClient db;
    private final JsonMapper json;
    private final BusinessNumbers numbers;
    private final AssetPermission permission;

    @Value("${moduta.migration.bucket:}")
    private String bucket = "";

    public record Owner(
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq) {}

    public record Entry(Owner owner, Map<String, String> values) {}

    public record File(String kind, String objectRef, String contentHash, int count, List<Entry> rows) {}

    public record Input(
            String config,
            String org,
            String phase,
            String version,
            String bundle,
            String scope,
            OffsetDateTime cutoff,
            String closure,
            OffsetDateTime closed,
            int closing,
            int excluded,
            int openTrades,
            @Nullable String previous,
            @Nullable String correction,
            String accountManifest,
            List<File> files) {}

    public record Receipt(
            String migrationId, String status, @Nullable String reason) {}

    private static final Map<String, Set<String>> COLUMNS = Map.of(
            "MEMBER",
            Set.of("memberDataRef"),
            "DROPPED",
            Set.of("closeReason"),
            "PASS",
            Set.of(
                    "legacyPassId",
                    "productName",
                    "minutesPerUse",
                    "validDays",
                    "passStatus",
                    "startedAt",
                    "expiresAt",
                    "used"),
            "RENTAL",
            Set.of(
                    "legacyRentalId",
                    "startedAt",
                    "endedAt",
                    "rentStationId",
                    "returnStationId",
                    "bikeNo",
                    "legacyFee",
                    "legacyFeeUnit",
                    "endReason"),
            "WALLET",
            Set.of("legacyWalletId", "sourceAmount", "walletUnit", "walletSeq", "sourceRecordId"));

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("이관 판 대조 실패");
    }

    private String next() {
        return numbers.nextUuid().toString();
    }

    private String digest(Object data) {
        return ReceiveAssets.digest(json.writeValueAsBytes(data));
    }

    @Transactional
    public Receipt execute(Input in) {
        require(Set.of("PRELIMINARY", "ROSTER", "FINAL").contains(in.phase)
                && in.org.matches("[A-Z0-9_]{1,40}")
                && in.bundle.matches("[A-Za-z0-9_-]{1,40}")
                && in.version.matches("[A-Za-z0-9_-]{1,40}"));
        String hash = digest(in);
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(in.org)
                .query((r, i) -> true)
                .single();
        var previous = db.sql(
                        "select migration_id,status,reason_code,manifest_hash from migration where legacy_org_id=? and phase=? and cutoff_at=? and source_version=?")
                .params(in.org, in.phase, in.cutoff, in.version)
                .query((r, i) -> {
                    require(hash.equals(r.getString(4)));
                    return new Receipt(r.getString(1), r.getString(2), r.getString(3));
                })
                .optional();
        if (previous.isPresent()) return previous.get();
        require(db.sql(
                                "select count(*) from tenant_state where singleton_id=1 and migration_scope='REQUIRED' and scope_ref=? and jsonb_exists(scope_org_ids,?) and status<>'ENDED'")
                        .params(in.scope, in.org)
                        .query(Integer.class)
                        .single()
                == 1);
        String id = next();
        boolean prep = in.phase.equals("PRELIMINARY"), last = in.phase.equals("FINAL");
        db.sql(
                        "insert into migration(migration_id,bundle_ref,legacy_org_id,phase,transfer_scope_ref,cutoff_at,source_version,manifest_hash) values(?,?,?,?,?,?,?,?)")
                .params(id, in.bundle, in.org, in.phase, in.scope, in.cutoff, in.version, hash)
                .update();
        String error = null;
        try {
            validate(in);
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            error = "ITG_SCHEMA_INVALID";
        }
        if (last && in.openTrades != 0) error = "ITG_TRADE_OPEN";
        if (error != null) {
            db.sql("update migration set status='HELD',reason_code=? where migration_id=?")
                    .params(error, id)
                    .update();
            return new Receipt(id, "HELD", error);
        }
        if (!prep) store(in, id);
        String status = prep ? "PREPARED" : "VERIFIED";
        db.sql("update migration set is_current=false where legacy_org_id=? and phase=? and is_current")
                .params(in.org, in.phase)
                .update();
        db.sql("""
 update migration set is_current=true,status=?,previous_id=?,correction_ref=?,closure_id=?,closed_at=?,open_trades=?,closing_members=?,org_excluded_members=?,verified_at=clock_timestamp() where migration_id=?
 """)
                .param(status)
                .param(in.previous)
                .param(in.correction)
                .param(prep ? null : in.closure)
                .param(prep ? null : in.closed)
                .param(last ? in.openTrades : null)
                .param(prep ? null : in.closing)
                .param(prep ? null : in.excluded)
                .param(id)
                .update();
        return new Receipt(id, status, null);
    }

    private void validate(Input in) {
        boolean last = in.phase.equals("FINAL");
        require(bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"));
        String prefix = "s3://" + bucket + "/" + permission.region() + "/";
        String folder = in.org + "/" + in.version + "/" + in.bundle + "/";
        String account = prefix + "account/members/" + folder;
        require(in.accountManifest.equals(account + "manifest.json"));
        String local = prefix + "members/" + in.phase.toLowerCase(Locale.ROOT) + "/" + folder;
        require(!in.closure.isBlank()
                && !in.closed.isBefore(in.cutoff)
                && in.excluded >= 0
                && in.closing >= in.excluded);
        var systems = db.sql(
                        "select source_system_id,is_number_reused from source_config where legacy_org_id=? and data_kind='MEMBER' and valid_from<=now() and (valid_until is null or valid_until>now())")
                .param(in.org)
                .query((r, i) -> Map.entry(r.getString(1), r.getBoolean(2)))
                .list();
        require(db.sql(
                        "select exists(select from source_config where config_id=? and legacy_org_id=? and data_kind='MEMBER' and valid_from<=now() and (valid_until is null or valid_until>now()))")
                .params(in.config, in.org)
                .query(Boolean.class)
                .single());
        Set<Owner> members = new HashSet<>(), dropped = new HashSet<>(), owners = new HashSet<>();
        Set<String> files = new HashSet<>(), refs = new HashSet<>(), objects = new HashSet<>(), items = new HashSet<>();
        for (var file : in.files) {
            require(COLUMNS.containsKey(file.kind)
                    && files.add(file.kind)
                    && objects.add(file.objectRef)
                    && file.objectRef.matches(Pattern.quote(local) + "[A-Za-z0-9_-]+[.]csv")
                    && file.contentHash.matches("[a-f0-9]{64}")
                    && file.count == file.rows.size());
            for (var row : file.rows) {
                var o = row.owner;
                require(!o.legacyMemberId.isBlank()
                        && o.legacyMemberId.length() <= 80
                        && systems.stream()
                                .anyMatch(s ->
                                        s.getKey().equals(o.sourceSystemId) && (!s.getValue() || o.issueSeq != null)));
                if (o.issueSeq != null) require(!o.issueSeq.isBlank() && o.issueSeq.length() <= 40);
                var v = row.values;
                require(Objects.requireNonNull(COLUMNS.get(file.kind)).containsAll(v.keySet()));
                switch (file.kind) {
                    case "MEMBER" -> {
                        String ref = field(v, "memberDataRef");
                        require(members.add(o)
                                && refs.add(ref)
                                && ref.matches(Pattern.quote(account) + "records/[a-zA-Z0-9_-]+[.]json"));
                    }
                    case "DROPPED" ->
                        require(dropped.add(o)
                                && Set.of("REFUSED", "REVOKED", "LEGACY_LEFT").contains(field(v, "closeReason")));
                    default -> {
                        owners.add(o);
                        String source = itemKey(file.kind, v);
                        require(source.length() <= 80
                                && items.add(json.writeValueAsString(List.of(
                                        file.kind,
                                        file.kind.equals("RENTAL") ? "" : o.sourceSystemId,
                                        source,
                                        v.getOrDefault("walletSeq", "")))));
                        switch (file.kind) {
                            case "WALLET" -> {
                                require(field(v, "walletUnit").equals("POINT")
                                        && field(v, "sourceAmount").matches("[0-9]+([.][0-9]{1,4})?"));
                                field(v, "sourceRecordId");
                            }
                            case "RENTAL" -> {
                                require(!OffsetDateTime.parse(field(v, "endedAt"))
                                        .isBefore(OffsetDateTime.parse(field(v, "startedAt"))));
                                require(v.containsKey("legacyFee") == v.containsKey("legacyFeeUnit"));
                                if (v.containsKey("legacyFee"))
                                    require(field(v, "legacyFee").matches("[0-9]+")
                                            && field(v, "legacyFeeUnit").equals("KRW"));
                                require(field(v, "legacyRentalId").length() <= 80);
                                require(Set.of(
                                                "RETURNED",
                                                "ADMIN_RETURN",
                                                "THEFT_CONVERTED",
                                                "THEFT_REPORTED",
                                                "ADMIN_CLOSED")
                                        .contains(field(v, "endReason")));
                                field(v, "bikeNo");
                                field(v, "rentStationId");
                                field(v, "returnStationId");
                            }
                            case "PASS" -> {
                                require(Integer.parseInt(field(v, "minutesPerUse")) > 0
                                        && Integer.parseInt(field(v, "validDays")) > 0);
                                field(v, "productName");
                                require(Set.of("ACTIVE", "EXPIRED", "CANCELED", "REFUNDED")
                                        .contains(field(v, "passStatus")));
                                require(Set.of("true", "false").contains(field(v, "used")));
                                if ("true".equals(v.get("used"))) {
                                    require(OffsetDateTime.parse(field(v, "expiresAt"))
                                            .isAfter(OffsetDateTime.parse(field(v, "startedAt"))));
                                }
                            }
                            default -> throw new IllegalArgumentException();
                        }
                    }
                }
            }
        }
        require(files.equals(last ? COLUMNS.keySet() : Set.of("MEMBER"))
                && members.size() == in.closing - in.excluded
                && members.containsAll(owners));
        if (last || in.previous != null) {
            require(in.previous != null
                    && db.sql(
                                    "select exists(select from migration where migration_id=? and legacy_org_id=? and status='VERIFIED' and is_current and cutoff_at<=? and phase=?)")
                            .params(
                                    Objects.requireNonNull(in.previous),
                                    in.org,
                                    in.cutoff,
                                    in.correction == null && last ? "ROSTER" : in.phase)
                            .query(Boolean.class)
                            .single());
            var missing = new HashSet<>(db.sql(
                            "select source_system_id,legacy_member_id,issue_seq from migration_member join member_origin using(origin_id) where migration_id=?")
                    .param(in.previous)
                    .query((r, i) -> new Owner(r.getString(1), r.getString(2), r.getString(3)))
                    .list());
            missing.removeAll(members);
            require(missing.equals(dropped));
        } else
            require(in.correction == null
                    && !db.sql("select exists(select from migration where legacy_org_id=? and phase=? and is_current)")
                            .params(in.org, in.phase)
                            .query(Boolean.class)
                            .single());
    }

    private static String field(Map<String, String> v, String name) {
        String value = v.getOrDefault(name, "");
        require(!value.isBlank());
        return value;
    }

    private static String itemKey(String kind, Map<String, String> values) {
        return field(
                values,
                switch (kind) {
                    case "PASS" -> "legacyPassId";
                    case "RENTAL" -> "legacyRentalId";
                    default -> "legacyWalletId";
                });
    }

    private record Member(String id, String origin) {}

    private void store(Input in, String id) {
        Map<Owner, Member> members = new HashMap<>();
        for (var f : in.files.stream()
                .sorted(Comparator.comparing(a -> !a.kind.equals("MEMBER")))
                .toList()) {
            String fid = next();
            boolean memberFile = f.kind.equals("MEMBER");
            db.sql("""
 insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows,actual_rows,eligible_rows,invalid_rows,verified_at)
 values(?,?,?,?,?,?,?,?,?,?,?,clock_timestamp())
 """)
                    .param(fid)
                    .param(id)
                    .param(in.org)
                    .param(in.config)
                    .param(f.kind)
                    .param(f.objectRef)
                    .param(f.contentHash)
                    .param(f.count)
                    .param(f.count)
                    .param(memberFile ? f.count : null)
                    .param(memberFile ? 0 : null)
                    .update();
            int line = 1;
            for (var row : f.rows) {
                line++;
                var o = row.owner;
                var values = row.values;
                if (memberFile) {
                    db.sql(
                                    "insert into member_origin(origin_id,source_system_id,legacy_member_id,issue_seq) values(?,?,?,?) on conflict do nothing")
                            .param(next())
                            .param(o.sourceSystemId)
                            .param(o.legacyMemberId)
                            .param(o.issueSeq)
                            .update();
                    String origin = db.sql(
                                    "select origin_id from member_origin where source_system_id=? and legacy_member_id=? and issue_seq is not distinct from ? and terminated_at is null")
                            .param(o.sourceSystemId)
                            .param(o.legacyMemberId)
                            .param(o.issueSeq)
                            .query(String.class)
                            .single();
                    var member = new Member(next(), origin);
                    members.put(o, member);
                    db.sql(
                                    "insert into migration_member(member_id,migration_id,origin_id,status) values(?,?,?,'STAGED')")
                            .params(member.id, id, origin)
                            .update();
                    db.sql(
                                    "insert into temporary_record(record_id,file_id,line_no,member_id,account_ref,normalized_data) values(?,?,?,?,?,cast(? as jsonb))")
                            .params(
                                    next(),
                                    fid,
                                    line,
                                    member.id,
                                    field(values, "memberDataRef"),
                                    json.writeValueAsString(Map.of("manifest", in.accountManifest)))
                            .update();
                } else if (f.kind.equals("DROPPED")) {
                    db.sql(
                                    "insert into temporary_record(record_id,file_id,line_no,normalized_data) values(?,?,?,cast(? as jsonb))")
                            .params(next(), fid, line, json.writeValueAsString(row))
                            .update();
                } else {
                    var member = Objects.requireNonNull(members.get(o));
                    String key = itemKey(f.kind, values);
                    String hash = digest(new TreeMap<>(values));
                    db.sql("""
 insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,wallet_seq,wallet_unit,first_hash)
 values(?,?,?,?,?,?,?,?,?) on conflict do nothing
 """)
                            .param(next())
                            .param(member.origin)
                            .param(f.kind)
                            .param(in.org)
                            .param(o.sourceSystemId)
                            .param(key)
                            .param(values.get("walletSeq"))
                            .param(values.get("walletUnit"))
                            .param(hash)
                            .update();
                    String item = db.sql(
                                    "select item_id from item_origin where origin_id=? and kind=? and legacy_org_id=? and source_system_id=? and source_item_id=? and wallet_seq is not distinct from ?")
                            .param(member.origin)
                            .param(f.kind)
                            .param(in.org)
                            .param(o.sourceSystemId)
                            .param(key)
                            .param(values.get("walletSeq"))
                            .query(String.class)
                            .single();
                    String importId = next();
                    db.sql(
                                    "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values(?,?,?,?,?,'WAITING')")
                            .params(importId, fid, line, member.id, item)
                            .update();
                    db.sql(
                                    "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data,raw_balance,minutes_per_use) values(?,?,?,?,?,cast(? as jsonb),?,?)")
                            .param(next())
                            .param(fid)
                            .param(line)
                            .param(member.id)
                            .param(importId)
                            .param(json.writeValueAsString(values))
                            .param(values.get("sourceAmount"))
                            .param(f.kind.equals("PASS") ? Integer.valueOf(field(values, "minutesPerUse")) : null)
                            .update();
                }
            }
        }
    }
}
