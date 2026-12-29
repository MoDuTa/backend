package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.RightsClients.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class TransferRights {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final AssetPermission permission;
    private final Billing billing;
    private final Mileage mileage;
    private final Rental rental;

    private record Item(
            String id,
            String member,
            String origin,
            String item,
            String kind,
            String user,
            String org,
            String system,
            String code,
            String account,
            String version,
            String batch,
            String closure,
            OffsetDateTime closed,
            JsonNode values) {}

    private record Transfer(String id, Item item, JsonNode body, int attempt) {}

    private record Saved(String reference, String pass, String first) {}

    private static void check(boolean ok) {
        if (!ok) throw new IllegalArgumentException("권리 대조 실패");
    }

    private static String value(JsonNode v, String key) {
        String text = v.path(key).asString("");
        check(!text.isBlank());
        return text;
    }

    private static final String SOURCE = """
 from migration_item i join migration_member m using(member_id) join migration b using(migration_id)
 join member_origin o using(origin_id) join item_origin a on a.item_id=i.item_id and a.origin_id=o.origin_id
 join temporary_record t on t.import_item_id=i.import_item_id join tenant_state s on s.singleton_id=1
 join transfer_request q on q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.status='STORED'
 where b.status='VERIFIED' and b.phase='FINAL' and b.is_current and b.revoked_at is null and b.open_trades=0
 and m.status in ('KEEPING','APPLYING','COMPARING') and m.transfer_refused_at is null
 and o.user_id is not null and o.is_first_login_pending is false and o.terminated_at is null
 and s.status='ACTIVE' and s.service_opened_at<=clock_timestamp()
 and clock_timestamp()<s.service_opened_at+interval '3 years 30 days'
 and (clock_timestamp()<s.service_opened_at+interval '3 years' or o.first_login_completed_at<s.service_opened_at+interval '3 years'
 or (o.first_login_completed_at is null and not o.was_first_login_pending and o.first_login_source is null and q.account_result='LINKED'))
 and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE' and x.status<>'REJECTED')
 """;

    public List<String> pendingUsers() {
        return db.sql("select o.user_id " + SOURCE + """
 and (i.status in ('WAITING','RETRY') or (i.status='PROCESSING' and i.updated_at<now()-interval '5 minutes'))
 group by o.user_id order by min(i.updated_at),o.user_id limit 100
 """).query(String.class).list();
    }

    public void execute(String user) {
        var ids = db.sql("select i.import_item_id " + SOURCE + """
 and o.user_id=? and i.status in ('WAITING','PROCESSING','RETRY')
 order by a.kind,case when a.kind='PASS' and t.normalized_data->>'used'='true' then 0 else 1 end,
 (t.normalized_data->>'expiresAt')::timestamptz nulls last,a.source_system_id collate "C",a.source_item_id collate "C"
 """)
                .param(user)
                .query(String.class)
                .list();
        boolean passBlocked = false;
        for (var id : ids) {
            boolean skip = passBlocked;
            var work = Objects.requireNonNull(tx.execute(t -> prepare(id, user, skip)));
            if (work.isEmpty()) continue;
            var w = work.get();
            JsonNode response;
            try {
                response = switch (w.item.kind) {
                    case "PASS" -> billing.send(w.id, w.body);
                    case "WALLET" -> mileage.send(w.id, w.body);
                    case "RENTAL" -> rental.send(w.body);
                    default -> throw new IllegalArgumentException("권리 종류");
                };
            } catch (RuntimeException e) {
                tx.executeWithoutResult(t -> {
                    if (db.sql(
                                            "update transfer_request set status='UNKNOWN' where request_id=? and attempt_no=? and status='PROCESSING'")
                                    .params(w.id, w.attempt)
                                    .update()
                            == 1)
                        db.sql("update migration_item set status='RETRY' where import_item_id=?")
                                .param(id)
                                .update();
                });
                if (w.item.kind.equals("PASS")) passBlocked = true;
                continue;
            }
            var data = response.path("data");
            try {
                var saved = compare(w, data);
                tx.executeWithoutResult(t -> record(w, saved, data));
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                tx.executeWithoutResult(t -> hold(w, data));
                if (w.item.kind.equals("PASS")) passBlocked = true;
            }
        }
    }

    private Optional<Transfer> prepare(String id, String user, boolean skip) {
        var result = db.sql(
                        """
 select i.import_item_id,m.member_id,m.origin_id,i.item_id,a.kind,o.user_id,b.legacy_org_id,a.source_system_id,a.source_item_id,q.request_id,b.source_version,b.migration_id,b.closure_id,b.closed_at,t.normalized_data::text
 """ + SOURCE
                                + " and i.import_item_id=? and o.user_id=? and i.status in ('WAITING','RETRY','PROCESSING') for update of i,m,o")
                .params(id, user)
                .query((r, n) -> new Item(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7),
                        r.getString(8),
                        r.getString(9),
                        r.getString(10),
                        r.getString(11),
                        r.getString(12),
                        r.getString(13),
                        r.getObject(14, OffsetDateTime.class),
                        json.readTree(r.getString(15))))
                .optional();
        if (result.isEmpty()) return Optional.empty();
        var item = result.get();
        if (skip && item.kind.equals("PASS")) return Optional.empty();
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(item.item)
                .query((r, i) -> true)
                .single();
        var old = db.sql(
                        "select request_id from transfer_request where item_id=? and purpose=? and status not in ('REJECTED','ENDED')")
                .params(item.item, item.kind)
                .query(String.class)
                .optional();
        String request = old.orElseGet(() -> numbers.nextUuid().toString());
        JsonNode body = payload(item, request);
        String hash = ReceiveAssets.digest(json.writeValueAsBytes(body));
        int attempt = 1;
        if (old.isEmpty()) {
            db.sql("""
 insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,attempt_no)
 values(?,?,?,?,?,?,?,'PROCESSING',clock_timestamp(),1)
 """)
                    .params(request, item.member, item.origin, item.item, item.account, item.kind, hash)
                    .update();
            db.sql("update temporary_record set request_id=?,request_data=cast(? as jsonb) where import_item_id=?")
                    .params(request, body.toString(), id)
                    .update();
        } else {
            var retry = db.sql("""
 update transfer_request set attempt_no=attempt_no+1,status='PROCESSING' where request_id=? and member_id=? and request_hash=?
 and (status in ('UNKNOWN','RETRY') or (status='PROCESSING' and updated_at<now()-interval '5 minutes')) returning attempt_no
 """)
                    .params(request, item.member, hash)
                    .query(Integer.class)
                    .optional();
            if (retry.isEmpty()) return Optional.empty();
            attempt = retry.get();
        }
        db.sql("update migration_item set status='PROCESSING' where import_item_id=?")
                .param(id)
                .update();
        db.sql("update migration_member set status='APPLYING' where member_id=?")
                .param(item.member)
                .update();
        return Optional.of(new Transfer(request, item, body, attempt));
    }

    private JsonNode payload(Item i, String id) {
        var v = i.values;
        var body = json.createObjectNode().put("userId", i.user).put("tenantId", permission.region());
        switch (i.kind) {
            case "PASS" -> {
                String state = value(v, "passStatus");
                check(Set.of("ACTIVE", "EXPIRED", "CANCELED", "REFUNDED").contains(state));
                boolean used = v.path("used").asString("").equals("true");
                body.put("successionRequestId", id)
                        .put("sourceSystemId", i.system)
                        .put("sourcePassId", i.code)
                        .put("productName", value(v, "productName"))
                        .put("isUsed", used)
                        .put("rideMinutes", Integer.parseInt(value(v, "minutesPerUse")))
                        .put("validDays", Integer.parseInt(value(v, "validDays")))
                        .put("sourceStatus", state);
                if (used)
                    body.put("sourceStartedAt", value(v, "startedAt")).put("sourceExpiresAt", value(v, "expiresAt"));
            }
            case "RENTAL" -> {
                check(i.code.length() <= 80
                        && Set.of("RETURNED", "ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED")
                                .contains(value(v, "endReason")));
                body.put("reflectRequestId", id).put("legacyOrgId", i.org).put("legacyRentalId", i.code);
                for (String key :
                        List.of("bikeNo", "rentStationId", "returnStationId", "startedAt", "endedAt", "endReason"))
                    body.put(key, value(v, key));
                if (v.has("legacyFee"))
                    body.put("legacyFee", Long.parseLong(value(v, "legacyFee")))
                            .put("legacyFeeUnit", value(v, "legacyFeeUnit"));
            }
            case "WALLET" -> {
                body.put("requestId", id)
                        .put("legacyOrgId", i.org)
                        .put("sourceSystemId", i.system)
                        .put("closureRef", i.closure)
                        .put("closureConfirmedAt", i.closed.toString())
                        .put("sourceVersion", i.version)
                        .put("versionNo", 0)
                        .put("migrationRef", i.batch)
                        .put("accountRequestId", i.account)
                        .put("sourceRecordId", value(v, "sourceRecordId"))
                        .put("walletId", i.code)
                        .put("walletUnit", "POINT")
                        .put("sourceAmount", value(v, "sourceAmount"));
                if (v.hasNonNull("walletSeq")) body.put("walletSeq", value(v, "walletSeq"));
            }
            default -> throw new IllegalArgumentException();
        }
        return body;
    }

    private Saved compare(Transfer w, JsonNode data) {
        String result = value(data, "outcome");
        switch (w.item.kind) {
            case "PASS" -> {
                check(w.id.equals(value(data, "successionRequestId")) && result.equals("STORED"));
                String state = value(data, "initialState");
                check(Set.of("ISSUED", "WAITING", "EXPIRED").contains(state));
                return new Saved(
                        value(data, "successionId"),
                        state,
                        data.path("firstSuccessionRequestId").asString(""));
            }
            case "RENTAL" -> {
                check(w.id.equals(value(data, "reflectRequestId"))
                        && Set.of("SAVED", "LINKED").contains(result));
                var actual = data.path("saved");
                for (var key : w.body.propertyNames()) {
                    if (key.equals("reflectRequestId")) continue;
                    if (key.equals("startedAt") || key.equals("endedAt"))
                        check(OffsetDateTime.parse(value(actual, key))
                                .isEqual(OffsetDateTime.parse(value(w.body, key))));
                    else check(value(actual, key).equals(value(w.body, key)));
                }
                check(actual.hasNonNull("legacyFee") == w.body.hasNonNull("legacyFee")
                        && actual.hasNonNull("legacyFeeUnit") == w.body.hasNonNull("legacyFeeUnit"));
                return new Saved(value(data, "historyId"), "", "");
            }
            case "WALLET" -> {
                check(w.id.equals(value(data, "requestId"))
                        && Set.of("STORED", "LINKED").contains(result));
                for (String field : List.of("sourceRecordId", "walletUnit", "userId"))
                    check(value(data, field).equals(value(w.body, field)));
                BigDecimal expected = new BigDecimal(value(w.body, "sourceAmount"));
                check(expected.compareTo(new BigDecimal(value(data, "sourceAmount"))) == 0
                        && value(data, "conversionRule").equals("V1")
                        && data.path("initialPoints").isIntegralNumber()
                        && expected.toBigInteger()
                                .equals(data.path("initialPoints").bigIntegerValue()));
                return new Saved(
                        value(data, "migrationId"),
                        "",
                        data.path("firstRequestId").asString(""));
            }
            default -> throw new IllegalArgumentException();
        }
    }

    private void hold(Transfer w, JsonNode data) {
        String reason = data.path("outcome").asString("").equals("WITHDRAWING")
                ? "ITG_PASS_WITHDRAWAL_PENDING"
                : "ITG_TRANSFER_RESULT_INVALID";
        if (db.sql(
                                "update transfer_request set status='HELD',reason_code=?,responded_at=clock_timestamp() where request_id=? and attempt_no=? and status='PROCESSING'")
                        .params(reason, w.id, w.attempt)
                        .update()
                == 1)
            db.sql("update migration_item set status='HELD',reason_code=? where import_item_id=?")
                    .params(reason, w.item.id)
                    .update();
    }

    private void record(Transfer w, Saved result, JsonNode data) {
        if (db.sql("""
 update transfer_request set status='STORED',responded_at=clock_timestamp(),finalized_at=clock_timestamp(),result_ref=?,result_hash=?,pass_result=nullif(?,''),first_request_ref=nullif(nullif(?,''),request_id),original_expires_at=cast(nullif(?,'') as timestamptz) where request_id=? and attempt_no=? and status='PROCESSING'
 """)
                        .params(
                                result.reference,
                                ReceiveAssets.digest(json.writeValueAsBytes(data)),
                                result.pass,
                                result.first,
                                result.pass.equals("EXPIRED")
                                        ? w.body.path("sourceExpiresAt").asString("")
                                        : "",
                                w.id,
                                w.attempt)
                        .update()
                == 0) return;
        if (w.item.kind.equals("WALLET"))
            db.sql(
                            "insert into wallet_progress(item_id,first_request_id,verified_version,accepted_version,applied_version) values(?,?,0,0,0)")
                    .params(w.item.item, w.id)
                    .update();
        db.sql("update migration_item set status='CONFIRMED',compared_at=clock_timestamp() where import_item_id=?")
                .param(w.item.id)
                .update();
        db.sql("delete from temporary_record where import_item_id=?")
                .param(w.item.id)
                .update();
        db.sql("""
 update migration_member m set status='COMPLETED',compared_at=clock_timestamp()
 where m.member_id=? and m.status='APPLYING' and not exists(select from migration_item i where i.member_id=m.member_id and i.status not in ('CONFIRMED','EXCLUDED'))
 """).param(w.item.member).update();
    }
}
