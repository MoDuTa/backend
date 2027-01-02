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

    public record Entry(Owner owner, Map<String, String> values) {
        public Entry {
            var canonical = new TreeMap<String, String>();
            canonical.putAll(values);
            values = Collections.unmodifiableMap(canonical);
        }
    }

    public record File(
            String kind,
            String objectRef,
            String contentHash,
            int count,
            List<Entry> rows,
            @Nullable String configId) {
        public File(String kind, String objectRef, String contentHash, int count, List<Entry> rows) {
            this(kind, objectRef, contentHash, count, rows, null);
        }
    }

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
                    "used",
                    "unsupportedConditions"),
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
                    "endReason",
                    "returned",
                    "bikeRetired",
                    "stationRemoved",
                    "additionalFee"),
            "PAYMENT",
            Set.of(
                    "legacyPaymentId",
                    "paidAt",
                    "paidAmount",
                    "legacyPassId",
                    "productName",
                    "paymentMethod",
                    "paymentStatus",
                    "refundedAt",
                    "refundAmount"),
            "WALLET",
            Set.of("legacyWalletId", "sourceAmount", "walletUnit", "walletSeq", "sourceRecordId"));

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("이관 판 대조 실패");
    }

    private String next() {
        return numbers.nextUuid().toString();
    }

    private String digest(Object data) {
        return ReceiveAssets.digest(json.writer()
                .with(tools.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(data));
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
                                "select 1 from tenant_state where singleton_id=1 and migration_scope='REQUIRED' and scope_ref=? and jsonb_exists(scope_org_ids,?) and status in ('READY','ACTIVE') for share")
                        .params(in.scope, in.org)
                        .query(Integer.class)
                        .optional()
                        .orElse(0)
                == 1);
        require(bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"));
        for (var f : in.files) {
            String system = db.sql(
                            "select source_system_id from source_config where config_id=? and legacy_org_id=? and data_kind='MEMBER' and valid_from<=now() and (valid_until is null or valid_until>now()) for share")
                    .params(Objects.requireNonNullElse(f.configId, in.config), in.org)
                    .query(String.class)
                    .optional()
                    .orElseThrow(() -> new IllegalStateException("원천 설정 확인 필요"));
            require(f.rows.stream().allMatch(row -> system.equals(row.owner.sourceSystemId)));
        }
        if ("FINAL".equals(in.phase)
                && in.correction != null
                && db.sql("""
select b.migration_id from migration b where b.migration_id=? and b.legacy_org_id=? and b.phase='FINAL' and b.is_current and b.status='VERIFIED'
and b.phone_checked_at is null and b.precheck_failed_at is null and exists(select from migration_member m where m.migration_id=b.migration_id and m.status not in ('ENDED','COMPLETED'))
for update
""")
                        .params(Objects.requireNonNull(in.previous), in.org)
                        .query(String.class)
                        .optional()
                        .isPresent()) throw new IllegalStateException("ITG_PRECHECK_INCOMPLETE");
        if ("FINAL".equals(in.phase)
                && in.correction != null
                && db.sql("""
select exists(select from migration b join migration_file f on f.migration_id=b.migration_id and f.kind='DROPPED'
join temporary_record t on t.file_id=f.file_id
join migration_member m on m.migration_id=b.previous_id join member_origin o on o.origin_id=m.origin_id
where b.migration_id=? and b.legacy_org_id=? and b.is_current and o.terminated_at is null
and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE')
and o.source_system_id=t.normalized_data->'owner'->>'sourceSystemId'
and o.legacy_member_id=t.normalized_data->'owner'->>'legacyMemberId'
and o.issue_seq is not distinct from (t.normalized_data->'owner'->>'issueSeq'))
""")
                        .params(Objects.requireNonNull(in.previous), in.org)
                        .query(Boolean.class)
                        .single()) throw new IllegalStateException("ITG_CLOSE_PENDING");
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
            error = e instanceof BundleMismatch ? "ITG_BUNDLE_MISMATCH" : "ITG_SCHEMA_INVALID";
        }
        if (last && in.openTrades != 0) error = "ITG_TRADE_OPEN";
        if (error != null) {
            db.sql("update migration set status='HELD',reason_code=? where migration_id=?")
                    .params(error, id)
                    .update();
            return new Receipt(id, "HELD", error);
        }
        // 최초 확정본을 저장해 명단 원문을 정리하기 전에 Account의 직전 판 검사를 확인한다.
        if (last
                && in.correction == null
                && db.sql("""
select 1 from migration b where migration_id=? and legacy_org_id=? and phase='ROSTER' and is_current
and status='VERIFIED' and revoked_at is null and ((phone_checked_at is not null and phone_checked_version=source_version)
or not exists(select from migration_member m where m.migration_id=b.migration_id and m.status<>'ENDED')) for update
""")
                        .params(Objects.requireNonNull(in.previous), in.org)
                        .query(Integer.class)
                        .optional()
                        .isEmpty()) throw new IllegalStateException("ITG_PRECHECK_INCOMPLETE");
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
        if (!prep && in.previous != null) {
            // 전송 후 재대조에 필요한 요청 원문은 보존한다.
            db.sql(
                            "delete from temporary_record r using migration_file f where f.file_id=r.file_id and f.migration_id=? and r.request_id is null and not exists(select 1 from transfer_request q where q.member_id=r.member_id and q.status in ('UNKNOWN','PROCESSING','RETRY'))")
                    .param(in.previous)
                    .update();
        }
        return new Receipt(id, status, null);
    }

    private static final class BundleMismatch extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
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
        Set<String> parts = new HashSet<>(), files = new HashSet<>(), refs = new HashSet<>(), objects = new HashSet<>();
        for (var file : in.files) {
            require(COLUMNS.containsKey(file.kind)
                    && parts.add(file.kind + ":" + Objects.requireNonNullElse(file.configId, in.config))
                    && objects.add(file.objectRef)
                    && file.objectRef.matches(Pattern.quote(local) + "[A-Za-z0-9_-]+[.]csv")
                    && file.contentHash.matches("[a-f0-9]{64}")
                    && file.count == file.rows.size());
            files.add(file.kind);
            for (var row : file.rows) {
                var o = row.owner;
                var v = row.values;
                require(Objects.requireNonNull(COLUMNS.get(file.kind)).containsAll(v.keySet()));
                if (Set.of("PAYMENT", "RENTAL").contains(file.kind) && o.legacyMemberId.isBlank()) continue;
                require(systems.stream().anyMatch(entry -> entry.getKey().equals(o.sourceSystemId)));
                if (in.phase.equals("PRELIMINARY")) {
                    require(!o.legacyMemberId.isBlank() && o.legacyMemberId.length() <= 80);
                    require(
                            o.issueSeq == null
                                    ? systems.stream()
                                            .noneMatch(e -> e.getKey().equals(o.sourceSystemId) && e.getValue())
                                    : !o.issueSeq.isBlank() && o.issueSeq.length() <= 40);
                }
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
                    }
                }
            }
        }
        if (last) files.add("PAYMENT");
        if (!files.equals(last ? COLUMNS.keySet() : Set.of("MEMBER"))
                || members.size() != in.closing - in.excluded
                || !members.containsAll(owners)) throw new BundleMismatch();
        if (last || in.previous != null) {
            boolean correction = in.correction != null;
            if (in.correction != null) require(!in.correction.isBlank());
            String expected = correction ? in.phase : last ? "ROSTER" : "PRELIMINARY";
            require((correction || !in.phase.equals("PRELIMINARY"))
                    && in.previous != null
                    && db.sql("""
select exists(select from migration where migration_id=? and legacy_org_id=? and is_current and cutoff_at<=?
 and phase=? and status=? and (? or not exists(select from migration where legacy_org_id=? and phase=? and is_current)))
""")
                            .params(
                                    Objects.requireNonNull(in.previous),
                                    in.org,
                                    in.cutoff,
                                    expected,
                                    expected.equals("PRELIMINARY") ? "PREPARED" : "VERIFIED",
                                    correction,
                                    in.org,
                                    in.phase)
                            .query(Boolean.class)
                            .single());
            var missing = new HashSet<>(db.sql(
                            "select source_system_id,legacy_member_id,issue_seq from migration_member join member_origin using(origin_id) where migration_id=?")
                    .param(in.previous)
                    .query((r, i) -> new Owner(r.getString(1), r.getString(2), r.getString(3)))
                    .list());
            missing.removeAll(members);
            if (!missing.equals(dropped)) throw new BundleMismatch();
        } else
            require(in.correction == null
                    && !db.sql("select exists(select from migration where legacy_org_id=? and phase=? and is_current)")
                            .params(in.org, in.phase)
                            .query(Boolean.class)
                            .single());
    }

    private static void validateItem(String kind, Map<String, String> v) {
        require(itemKey(kind, v).length() <= 80);
        switch (kind) {
            case "PAYMENT" -> {
                if (v.containsKey("legacyPassId"))
                    require(v.getOrDefault("legacyPassId", "").length() <= 80);
                require(field(v, "productName").length() <= 100);
                for (String k : List.of("productName", "paymentMethod", "paymentStatus")) field(v, k);
                var paid = PaymentTime.parse(field(v, "paidAt"));
                require(field(v, "paidAmount").matches("[0-9]+")
                        && new java.math.BigInteger(field(v, "paidAmount")).signum() > 0);
                require(Set.of("PAID", "REFUNDED", "PARTIALLY_REFUNDED").contains(field(v, "paymentStatus")));
                if (!"PAID".equals(v.get("paymentStatus"))
                        || v.containsKey("refundAmount")
                        || v.containsKey("refundedAt")) {
                    require(!"PAID".equals(v.get("paymentStatus")));
                    require(!PaymentTime.parse(field(v, "refundedAt")).precedes(paid));
                    require(new java.math.BigInteger(field(v, "refundAmount")).signum() > 0
                            && field(v, "refundAmount").matches("[0-9]+")
                            && new java.math.BigInteger(field(v, "refundAmount"))
                                            .compareTo(new java.math.BigInteger(field(v, "paidAmount")))
                                    <= 0);
                }
            }
            case "WALLET" -> {
                require(field(v, "walletUnit").equals("POINT")
                        && field(v, "sourceAmount").matches("[0-9]+([.][0-9]{1,4})?")
                        && new java.math.BigDecimal(field(v, "sourceAmount"))
                                        .compareTo(java.math.BigDecimal.valueOf(2147483648L))
                                < 0);
                field(v, "sourceRecordId");
                if (v.containsKey("walletSeq")) require(field(v, "walletSeq").length() <= 40);
            }
            case "RENTAL" -> {
                require(!OffsetDateTime.parse(field(v, "endedAt"))
                        .isBefore(OffsetDateTime.parse(field(v, "startedAt"))));
                require(v.containsKey("legacyFee") == v.containsKey("legacyFeeUnit"));
                if (v.containsKey("legacyFee"))
                    require(field(v, "legacyFee").matches("[0-9]+")
                            && Integer.parseInt(field(v, "legacyFee")) >= 0
                            && field(v, "legacyFeeUnit").equals("KRW"));
                require(field(v, "legacyRentalId").length() <= 80);
                require(Set.of("RETURNED", "ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED")
                        .contains(field(v, "endReason")));
                field(v, "bikeNo");
                field(v, "rentStationId");
                if (v.containsKey("returned")) require(Set.of("true", "false").contains(field(v, "returned")));

                for (String k : List.of("bikeRetired", "stationRemoved"))
                    if (v.containsKey(k)) require(Set.of("true", "false").contains(field(v, k)));
            }
            case "PASS" -> {
                require(Integer.parseInt(field(v, "minutesPerUse")) > 0 && Integer.parseInt(field(v, "validDays")) > 0);
                field(v, "productName");
                require(Set.of("ACTIVE", "EXPIRED", "CANCELED", "REFUNDED").contains(field(v, "passStatus")));
                require(Set.of("true", "false").contains(field(v, "used")));
                if (v.containsKey("startedAt")) OffsetDateTime.parse(field(v, "startedAt"));
                if (v.containsKey("expiresAt")) OffsetDateTime.parse(field(v, "expiresAt"));
                if ("true".equals(v.get("used"))) {
                    require(OffsetDateTime.parse(field(v, "expiresAt"))
                            .isAfter(OffsetDateTime.parse(field(v, "startedAt"))));
                }
            }
            default -> throw new IllegalArgumentException();
        }
    }

    private void issue(String id, String file, String kind, int line, String code) {
        db.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,file_id,line_no,action_status,required_evidence,is_correction,opened_at)
values(?,'MIGRATION',?,'F-ITG-08',?,?,?,?,?,'NEEDED','SOURCE_VERSION',false,now())
""")
                .params(next(), id, file + "-" + line, code, kind, file, line)
                .update();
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
                    case "PAYMENT" -> "legacyPaymentId";
                    case "PASS" -> "legacyPassId";
                    case "RENTAL" -> "legacyRentalId";
                    default -> "legacyWalletId";
                });
    }

    private record Member(String id, String origin) {}

    private record PaymentKey(String system, String payment) {}

    private static boolean missingRefund(Map<String, String> v) {
        return Set.of("REFUNDED", "PARTIALLY_REFUNDED").contains(v.getOrDefault("paymentStatus", ""))
                && (v.getOrDefault("refundedAt", "").isBlank()
                        || v.getOrDefault("refundAmount", "").isBlank());
    }

    private void store(Input in, String id) {
        // 한 판에서 원천 번호가 같으면 환불 누락 행이 뒤에 있어도 결제 전체를 제외한다.
        var excludedPayments = new HashSet<PaymentKey>();
        for (var file : in.files)
            if (file.kind.equals("PAYMENT"))
                for (var entry : file.rows) {
                    String number = entry.values.getOrDefault("legacyPaymentId", "");
                    if (!number.isBlank() && missingRefund(entry.values))
                        excludedPayments.add(new PaymentKey(entry.owner.sourceSystemId, number));
                }

        var conflicts = new HashSet<String>();
        Map<String, String> seen = new java.util.HashMap<>();
        var reused = new HashSet<>(db.sql(
                        "select source_system_id from source_config where legacy_org_id=? and data_kind='MEMBER' and is_number_reused and valid_from<=now() and (valid_until is null or valid_until>now())")
                .param(in.org)
                .query(String.class)
                .list());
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
                    .param(Objects.requireNonNullElse(f.configId, in.config))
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
                var values = new TreeMap<>(row.values);
                for (String optional : List.of(
                        "returned",
                        "bikeRetired",
                        "stationRemoved",
                        "walletSeq",
                        "startedAt",
                        "expiresAt",
                        "refundedAt",
                        "refundAmount",
                        "legacyFee",
                        "legacyPassId",
                        "legacyFeeUnit")) if (values.getOrDefault(optional, "").isBlank()) values.remove(optional);
                if (f.kind.equals("WALLET")
                        && values.getOrDefault("legacyWalletId", "").isBlank()) {
                    values.put("legacyWalletId", o.legacyMemberId);
                    if (values.getOrDefault("sourceRecordId", "").isBlank())
                        values.put("sourceRecordId", o.legacyMemberId);
                }

                if (o.legacyMemberId.isBlank()
                        || o.legacyMemberId.length() > 80
                        || (o.issueSeq == null
                                ? reused.contains(o.sourceSystemId)
                                : o.issueSeq.isBlank() || o.issueSeq.length() > 40)) {
                    issue(id, fid, f.kind, line, "ITG_SCHEMA_INVALID");
                    continue;
                }
                if (memberFile) {
                    db.sql(
                                    "insert into member_origin(origin_id,source_system_id,legacy_member_id,issue_seq) values(?,?,?,?) on conflict do nothing")
                            .param(next())
                            .param(o.sourceSystemId)
                            .param(o.legacyMemberId)
                            .param(o.issueSeq)
                            .update();
                    var originId = db.sql(
                                    "select origin_id from member_origin where source_system_id=? and legacy_member_id=? and issue_seq is not distinct from ? and terminated_at is null")
                            .param(o.sourceSystemId)
                            .param(o.legacyMemberId)
                            .param(o.issueSeq)
                            .query(String.class)
                            .optional();
                    if (originId.isEmpty()
                            || db.sql(
                                            "select exists(select from migration_member where origin_id=? and (transfer_refused_at is not null or refusal_received_at is not null))")
                                    .param(originId.get())
                                    .query(Boolean.class)
                                    .single()) {
                        issue(id, fid, f.kind, line, "ITG_MEMBER_CONFLICT");
                        continue;
                    }
                    String origin = originId.get();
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
                    if ("REFUSED".equals(values.get("closeReason"))) {
                        db.sql("""
 update migration_member m set status='HELD',hold_reason='ITG_TRANSFER_BLOCKED',refusal_received_at=now()
 from member_origin o where m.origin_id=o.origin_id and m.migration_id=? and o.source_system_id=? and o.legacy_member_id=? and o.issue_seq is not distinct from ? and m.status not in ('ENDED','COMPLETED') and m.transfer_refused_at is null
 """)
                                .param(in.previous)
                                .param(o.sourceSystemId)
                                .param(o.legacyMemberId)
                                .param(o.issueSeq)
                                .update();
                    }

                    db.sql(
                                    "insert into temporary_record(record_id,file_id,line_no,normalized_data) values(?,?,?,cast(? as jsonb))")
                            .params(next(), fid, line, json.writeValueAsString(row))
                            .update();
                } else {
                    var member = members.get(o);
                    if (member == null) {
                        issue(id, fid, f.kind, line, "ITG_MEMBER_CONFLICT");
                        continue;
                    }
                    if (f.kind.equals("PAYMENT")
                            && (missingRefund(values)
                                    || excludedPayments.contains(new PaymentKey(
                                            o.sourceSystemId, values.getOrDefault("legacyPaymentId", ""))))) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,status,reason_code) values(?,?,?,?,'EXCLUDED','MISSING_REFUND')")
                                .params(next(), fid, line, member.id)
                                .update();
                        continue;
                    }
                    try {
                        validateItem(f.kind, values);
                    } catch (IllegalArgumentException | java.time.DateTimeException e) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,status,reason_code) values(?,?,?,?,'HELD','ITG_SCHEMA_INVALID')")
                                .params(next(), fid, line, member.id)
                                .update();
                        issue(id, fid, f.kind, line, "ITG_SCHEMA_INVALID");
                        continue;
                    }
                    boolean rental = f.kind.equals("RENTAL");
                    boolean missingFare = rental && !values.containsKey("legacyFee");
                    boolean missingStation = rental
                            && "true".equals(values.get("returned"))
                            && values.getOrDefault("returnStationId", "").isBlank();
                    boolean outdated = rental
                            && !missingFare
                            && db.sql("""
select coalesce(returned_on < (opened - interval '5 years')::date or (returned_on < (opened - interval '1 year')::date and ?),false)
from (select (cast(? as timestamptz) at time zone 'Asia/Seoul')::date as returned_on,(service_opened_at at time zone 'Asia/Seoul')::date opened from tenant_state where singleton_id=1) dates
""")
                                    .params(field(values, "legacyFee").matches("0+"), field(values, "endedAt"))
                                    .query(Boolean.class)
                                    .single();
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
                    var foundItem = db.sql(
                                    "select item_id from item_origin where origin_id=? and kind=? and legacy_org_id=? and source_system_id=? and source_item_id=? and wallet_seq is not distinct from ?")
                            .param(member.origin)
                            .param(f.kind)
                            .param(in.org)
                            .param(o.sourceSystemId)
                            .param(key)
                            .param(values.get("walletSeq"))
                            .query(String.class)
                            .optional();
                    if (foundItem.isEmpty()) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,status,reason_code) values(?,?,?,?,'HELD','ITG_MEMBER_CONFLICT')")
                                .params(next(), fid, line, member.id)
                                .update();
                        if (rental) conflicts.add(key);
                        if (rental) db.sql("""
update migration_item i set status='HELD',reason_code='ITG_TRANSFER_CONFLICT'
from item_origin o,migration_file f where i.item_id=o.item_id and i.file_id=f.file_id
and f.migration_id=? and o.kind='RENTAL' and o.legacy_org_id=? and o.source_item_id=?
and i.status in ('WAITING','EXCLUDED','HELD')
""").params(id, in.org, key).update();
                        issue(id, fid, f.kind, line, "ITG_MEMBER_CONFLICT");
                        continue;
                    }
                    var item = foundItem.get();
                    String prior = seen.putIfAbsent(item, hash);
                    boolean first = prior == null;
                    if (!first && !hash.equals(prior)) {
                        db.sql(
                                        "update migration_item set status='HELD',reason_code='ITG_TRANSFER_CONFLICT' where item_id=? and member_id=? and status in ('WAITING','EXCLUDED')")
                                .params(item, member.id)
                                .update();
                        issue(id, fid, f.kind, line, "ITG_MEMBER_CONFLICT");
                        continue;
                    }
                    if (!first) continue;
                    String exclusion = missingFare
                            ? "MISSING_FARE"
                            : outdated
                                    ? "OLD_RENTAL"
                                    : "true".equals(values.get("bikeRetired"))
                                            ? "RETIRED_BIKE"
                                            : "true".equals(values.get("stationRemoved"))
                                                    ? "REMOVED_STATION"
                                                    : f.kind.equals("PASS")
                                                                    && (!"ACTIVE".equals(values.get("passStatus"))
                                                                            || (values.containsKey("expiresAt")
                                                                                    && !OffsetDateTime.parse(field(
                                                                                                    values,
                                                                                                    "expiresAt"))
                                                                                            .isAfter(in.closed)))
                                                            ? "INACTIVE_PASS"
                                                            : f.kind.equals("RENTAL")
                                                                            && "false".equals(values.get("returned"))
                                                                    ? "CLOSED_WITHOUT_RETURN"
                                                                    : "";
                    String importId = next();
                    if (rental && conflicts.contains(key)) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status,reason_code) values(?,?,?,?,?,'HELD','ITG_TRANSFER_CONFLICT')")
                                .params(importId, fid, line, member.id, item)
                                .update();
                        continue;
                    }
                    if (rental && exclusion.isEmpty() && (!values.containsKey("returned") || missingStation)) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status,reason_code) values(?,?,?,?,?,'HELD','ITG_RENTAL_MAPPING_UNKNOWN')")
                                .params(importId, fid, line, member.id, item)
                                .update();
                        issue(id, fid, f.kind, line, "ITG_RENTAL_MAPPING_UNKNOWN");
                        continue;
                    }
                    if ("INACTIVE_PASS".equals(exclusion)
                            && db.sql(
                                            "select exists(select from transfer_request where item_id=? and purpose='PASS' and status in ('PROCESSING','UNKNOWN','RETRY'))")
                                    .param(item)
                                    .query(Boolean.class)
                                    .single()) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status,reason_code) values(?,?,?,?,?,'HELD','ITG_COMPARISON_PENDING')")
                                .params(importId, fid, line, member.id, item)
                                .update();
                        issue(id, fid, f.kind, line, "ITG_COMPARISON_PENDING");
                        continue;
                    }
                    if (!exclusion.isEmpty()) {
                        db.sql(
                                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status,reason_code) values(?,?,?,?,?,'EXCLUDED',?)")
                                .params(importId, fid, line, member.id, item, exclusion)
                                .update();
                        continue;
                    }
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
            if (memberFile)
                db.sql("update migration_file set invalid_rows=?,eligible_rows=actual_rows-? where file_id=?")
                        .params(
                                f.count
                                        - (int) f.rows.stream()
                                                .filter(r -> members.containsKey(r.owner))
                                                .count(),
                                f.count
                                        - (int) f.rows.stream()
                                                .filter(r -> members.containsKey(r.owner))
                                                .count(),
                                fid)
                        .update();
        }
    }
}
