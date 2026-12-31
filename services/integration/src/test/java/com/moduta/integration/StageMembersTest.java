package com.moduta.integration;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.StageMembers;
import com.moduta.integration.application.StageMembers.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest(properties = "moduta.migration.bucket=demo-bucket")
class StageMembersTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.moduta.integration.infra.MigrationAccountClient client;

    @Autowired
    com.moduta.integration.application.RegisterMembers register;

    @Autowired
    tools.jackson.databind.json.JsonMapper json;

    @Autowired
    JdbcClient db;

    @Autowired
    StageMembers service;

    @Autowired
    com.moduta.integration.application.CloseDroppedMembers closeDropped;

    private final Owner owner = new Owner("SOURCE", "0001", "01");

    @BeforeEach
    void init() {
        var fixture = new MigrationFixtures(db);
        fixture.tenant("1 day");
        fixture.source();
    }

    private Input input(String phase, String version, String prior, int open, boolean privateField) {
        return input(phase, version, prior, open, privateField, "ACTIVE", "B1");
    }

    private Input input(
            String phase,
            String version,
            String prior,
            int open,
            boolean privateField,
            String passStatus,
            String bikeNo) {
        var files = new ArrayList<File>();
        String acct = "s3://demo-bucket/001/account/members/ORG/" + version + "/B/";
        String prefix = "s3://demo-bucket/001/members/" + phase.toLowerCase(Locale.ROOT) + "/ORG/" + version + "/B/";
        var values = new TreeMap<String, String>();
        values.put("memberDataRef", acct + "records/x.json");
        if (privateField) values.put("phone", "forbidden");
        files.add(new File("MEMBER", prefix + "members.csv", "a".repeat(64), 1, List.of(new Entry(owner, values))));
        if (phase.equals("FINAL")) {
            files.add(new File("DROPPED", prefix + "dropped.csv", "b".repeat(64), 0, List.of()));
            files.add(new File(
                    "PASS",
                    prefix + "pass.csv",
                    "c".repeat(64),
                    1,
                    List.of(new Entry(
                            owner,
                            Map.of(
                                    "legacyPassId",
                                    "P",
                                    "productName",
                                    "일일권",
                                    "minutesPerUse",
                                    "60",
                                    "validDays",
                                    "1",
                                    "passStatus",
                                    passStatus,
                                    "used",
                                    "false")))));
            files.add(new File(
                    "RENTAL",
                    prefix + "rental.csv",
                    "d".repeat(64),
                    1,
                    List.of(new Entry(
                            owner,
                            Map.of(
                                    "bikeNo",
                                    bikeNo,
                                    "rentStationId",
                                    "S1",
                                    "returnStationId",
                                    "S2",
                                    "legacyRentalId",
                                    "R",
                                    "startedAt",
                                    "2026-01-01T01:00:00Z",
                                    "endedAt",
                                    "2026-01-01T02:00:00Z",
                                    "endReason",
                                    "RETURNED",
                                    "returned",
                                    "true",
                                    "legacyFee",
                                    "100",
                                    "legacyFeeUnit",
                                    "KRW")))));
            files.add(new File(
                    "WALLET",
                    prefix + "wallet.csv",
                    "e".repeat(64),
                    1,
                    List.of(new Entry(
                            owner,
                            Map.of(
                                    "legacyWalletId",
                                    "W",
                                    "sourceRecordId",
                                    "ONE",
                                    "walletUnit",
                                    "POINT",
                                    "sourceAmount",
                                    "1.1250")))));
        }
        var date = OffsetDateTime.parse("2026-12-22T01:00:00Z");
        return new Input(
                "config",
                "ORG",
                phase,
                version,
                "B",
                "scope",
                date,
                "closure",
                date,
                2,
                1,
                open,
                prior.isBlank() ? null : prior,
                null,
                acct + "manifest.json",
                files);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "ACTIVE,0,EXCLUDED",
        "ACTIVE,-1,EXCLUDED",
        "ACTIVE,1,WAITING",
        "REFUNDED,1,EXCLUDED",
        "CANCELED,1,EXCLUDED"
    })
    @DisplayName("F-ITG-08 종료 확정 시각의 이용권 만료 경계와 취소·환불 제외")
    void passAtClosure(String status, int seconds, String expected) {
        var x = input("FINAL", "v2", roster(), 0, false, status, "B");
        var v = new TreeMap<>(x.files().get(2).rows().getFirst().values());
        v.put("expiresAt", x.closed().plusSeconds(seconds).toString());
        rows(x, 2, new Entry(owner, v));
        service.execute(x);
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='PASS'")
                        .query(String.class)
                        .single())
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("F-ITG-08 다른 회원에게 연결된 이용권은 현재 회원의 보류 항목으로 남긴다")
    void ownerConflict() {
        var prior = roster();
        db.sql(
                        "insert into member_origin(origin_id,source_system_id,legacy_member_id) values('other','SOURCE','different')")
                .update();
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash) values('prev','other','PASS','ORG','SOURCE','P',repeat('a',64))")
                .update();
        service.execute(input("FINAL", "v2", prior, 0, false));
        assertThat(db.sql(
                                "select count(*) from migration_item where member_id is not null and status='HELD' and reason_code='ITG_MEMBER_CONFLICT'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-07 준비본과 개인정보 혼입 파일은 회원·거래를 저장하지 않는다")
    void privacy() {
        assertThat(service.execute(input("PRELIMINARY", "v0", "", 0, false)).status())
                .isEqualTo("PREPARED");
        var held = service.execute(input("ROSTER", "v1", "", 0, true));
        assertThat(held.status()).isEqualTo("HELD");
        assertThat(db.sql("select count(*) from member_origin")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-08 진행 중 거래를 보류하고 종료 판을 다시 받아도 같은 회원과 권리를 한 번만 임시 저장한다")
    void finalVersion() {
        var roster = service.execute(input("ROSTER", "v1", "", 0, false));
        assertThat(roster.status()).isEqualTo("VERIFIED");
        assertThat(service.execute(input("FINAL", "v2", roster.migrationId(), 1, false))
                        .reason())
                .isEqualTo("ITG_TRADE_OPEN");
        var data = input("FINAL", "v3", roster.migrationId(), 0, false);
        assertThatThrownBy(() -> service.execute(data)).hasMessage("ITG_PRECHECK_INCOMPLETE");
        assertThat(db.sql("select count(*) from migration where source_version='v3'")
                        .query(Integer.class)
                        .single())
                .isZero();
        markChecked(roster.migrationId());
        var result = service.execute(data);
        assertThat(result.status()).isEqualTo("VERIFIED");
        assertThat(service.execute(data)).isEqualTo(result);
        assertThat(db.sql("select count(*) from member_origin")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("select count(*) from migration_item where status='WAITING'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(db.sql("select count(*) from transfer_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-08 행 오류와 사전 제외를 판 전체 오류와 구분")
    void invalidRights() {
        var prior = roster();
        assertThat(service.execute(input("FINAL", "v2", prior, 0, false, "UNUSED", ""))
                        .status())
                .isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from exception_case where file_kind='PASS' and line_no=2")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql(
                                "select count(*) from migration_item where status='HELD' and reason_code='ITG_SCHEMA_INVALID' and member_id is not null and item_id is null")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(db.sql("select count(*) from migration_item where status='WAITING'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThatThrownBy(() -> service.execute(input("FINAL", "v2", prior, 0, false, "ACTIVE", "B")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("F-ITG-08 만료 이용권은 전송 대상에서 제외")
    void expired() {
        var prior = roster();
        assertThat(service.execute(input("FINAL", "v2", prior, 0, false, "EXPIRED", "B"))
                        .status())
                .isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from migration_item where status='EXCLUDED'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-07 중지 기관 수집 금지")
    void paused() {
        db.sql("update tenant_state set status='PAUSED'").update();
        assertThatThrownBy(() -> service.execute(input("ROSTER", "v1", "", 0, false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("F-ITG-08 기존 결제 필수값과 환불 정보 확인")
    void payments() {
        var prior = roster();
        var in = input("FINAL", "v2", prior, 0, false);
        var paid = Map.of(
                "legacyPaymentId",
                "pay",
                "paidAt",
                "2026-01-01T00:00:00Z",
                "paidAmount",
                "100",
                "paymentStatus",
                "PAID",
                "paymentMethod",
                "CARD",
                "productName",
                "정기권",
                "legacyPassId",
                "P");
        var refund = new TreeMap<>(paid);
        refund.put("legacyPaymentId", "missing");
        refund.put("paymentStatus", "REFUNDED");
        var noAmount = new TreeMap<>(refund);
        noAmount.put("refundedAt", "2026-01-02");
        var noDate = new TreeMap<>(refund);
        noDate.put("refundAmount", "50");
        var zero = new TreeMap<>(paid);
        zero.put("legacyPaymentId", "zero");
        zero.put("paidAmount", "0");
        var zeroRefund = new TreeMap<>(refund);
        zeroRefund.put("legacyPaymentId", "zeroRefund");
        zeroRefund.put("refundedAt", "2026-01-02T00:00:00Z");
        zeroRefund.put("refundAmount", "0");
        var absent = new TreeMap<>(paid);
        absent.put("legacyPaymentId", "absent");
        absent.remove("legacyPassId");
        var blank = new TreeMap<>(absent);
        blank.put("paidAt", "2026-01-01");
        blank.put("legacyPaymentId", "blank");
        blank.put("legacyPassId", " ");
        in.files()
                .add(new File(
                        "PAYMENT",
                        "s3://demo-bucket/001/members/final/ORG/v2/B/pay.csv",
                        "b".repeat(64),
                        8,
                        List.of(
                                new Entry(owner, paid),
                                new Entry(owner, refund),
                                new Entry(owner, noAmount),
                                new Entry(owner, noDate),
                                new Entry(owner, zero),
                                new Entry(owner, zeroRefund),
                                new Entry(owner, absent),
                                new Entry(owner, blank))));
        assertThat(service.execute(in).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from item_origin where kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(db.sql("select count(*) from exception_case where file_kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(db.sql(
                                "select count(*) from migration_item where status='EXCLUDED' and reason_code='MISSING_REFUND'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(db.sql(
                                "select count(*) from temporary_record t join migration_item i using(import_item_id) where i.status='WAITING' and normalized_data->>'legacyPaymentId' in ('absent','blank') and not jsonb_exists(normalized_data,'legacyPassId')")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("F-ITG-08 검증된 후속 판만 이전 미전송 임시 자료를 정리한다")
    void retirePrevious() {
        var prior = roster();
        String count = "select count(*) from temporary_record join migration_file using(file_id) where migration_id=?";
        assertThat(db.sql(count).param(prior).query(Integer.class).single()).isPositive();
        service.execute(input("FINAL", "v2", prior, 1, false));
        assertThat(db.sql(count).param(prior).query(Integer.class).single()).isPositive();
        service.execute(input("FINAL", "v3", prior, 0, false));
        assertThat(db.sql(count).param(prior).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("F-ITG-08 원천 설정 보완 후 같은 판에 원천별 회원 파일 두 개 접수")
    void multipleSources() {
        var v = input("ROSTER", "multi", "", 0, false);
        var second = new Owner("OTHER", "0001", "01");
        v.files()
                .add(new File(
                        "MEMBER",
                        v.files().getFirst().objectRef().replace("members.csv", "other.csv"),
                        "e".repeat(64),
                        1,
                        List.of(new Entry(
                                second,
                                Map.of(
                                        "memberDataRef",
                                        v.accountManifest().replace("manifest.json", "records/y.json")))),
                        "other"));
        var batch = new Input(
                v.config(),
                v.org(),
                v.phase(),
                v.version(),
                v.bundle(),
                v.scope(),
                v.cutoff(),
                v.closure(),
                v.closed(),
                3,
                1,
                0,
                null,
                null,
                v.accountManifest(),
                v.files());
        assertThatThrownBy(() -> service.execute(batch)).isInstanceOf(IllegalStateException.class);
        assertThat(db.sql("select count(*) from migration").query(Integer.class).single())
                .isZero();
        db.sql(
                        "insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused) values('other','ORG','OTHER','MEMBER','1','1','location2',now(),false)")
                .update();
        assertThat(service.execute(batch).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select count(distinct config_id) from migration_file")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    private Input change(Input x, int closing, String correction) {
        return new Input(
                x.config(),
                x.org(),
                x.phase(),
                x.version(),
                x.bundle(),
                x.scope(),
                x.cutoff(),
                x.closure(),
                x.closed(),
                closing,
                x.excluded(),
                x.openTrades(),
                x.previous(),
                correction,
                x.accountManifest(),
                x.files());
    }

    private void rows(Input in, int index, Entry... entries) {
        var f = in.files().get(index);
        in.files().set(index, new File(f.kind(), f.objectRef(), f.contentHash(), entries.length, List.of(entries)));
    }

    private String roster() {
        var id = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
        markChecked(id);
        return id;
    }

    @Test
    @DisplayName("F-ITG-08 마감 집계와 누락 사유 대조 및 정정본 중복 접수")
    void revisions() {
        var prior = roster();
        assertThat(service.execute(change(input("FINAL", "x", prior, 0, false), 3, null))
                        .reason())
                .isEqualTo("ITG_BUNDLE_MISMATCH");
        var bad = input("FINAL", "b", prior, 0, false);
        rows(bad, 1, new Entry(owner, Map.of("closeReason", "REFUSED")));
        assertThat(service.execute(bad).reason()).isEqualTo("ITG_BUNDLE_MISMATCH");
        var first = service.execute(input("FINAL", "v2", prior, 0, false));
        var next = change(input("FINAL", "v3", first.migrationId(), 0, false), 2, "fix");
        assertThatThrownBy(() -> service.execute(next))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("ITG_PRECHECK_INCOMPLETE");
        markChecked(first.migrationId());
        var result = service.execute(next);
        assertThat(result.status()).isEqualTo("VERIFIED");
        var ordered = new TreeMap<String, String>(Comparator.reverseOrder());
        ordered.putAll(next.files().get(3).rows().getFirst().values());
        rows(next, 3, new Entry(owner, ordered));
        assertThat(service.execute(next)).isEqualTo(result);
    }

    @Test
    @DisplayName("F-ITG-08 요금 누락과 미반납은 사전 제외하며 확인 불가 행만 보류")
    void rentalCases() {
        var in = input("FINAL", "v2", roster(), 0, false);
        var a = new TreeMap<>(in.files().get(3).rows().getFirst().values());
        a.remove("legacyFee");
        a.remove("legacyFeeUnit");
        var b = new TreeMap<>(a);
        b.remove("returnStationId");
        b.put("legacyRentalId", "B");
        b.put("returned", "false");
        b.put("endReason", "THEFT_REPORTED");
        var c = new TreeMap<>(b);
        c.put("returned", "true");
        c.put("legacyRentalId", "C");
        c.put("legacyFee", "0");
        c.put("legacyFeeUnit", "KRW");
        var d = new TreeMap<>(a);
        d.remove("returned");
        d.put("legacyRentalId", "D");
        var e = new TreeMap<>(c);
        e.put("legacyRentalId", "E");
        e.put("bikeRetired", " ");
        e.put("stationRemoved", "true");
        var f = new TreeMap<>(e);
        f.put("legacyRentalId", "F");
        f.put("stationRemoved", "");
        f.put("returnStationId", "S2");
        var g = new TreeMap<>(f);
        g.remove("returned");
        g.put("legacyRentalId", "G");
        var h = new TreeMap<>(g);
        h.put("legacyRentalId", "H");
        h.put("bikeRetired", "true");
        rows(
                in,
                3,
                new Entry(owner, a),
                new Entry(owner, b),
                new Entry(owner, c),
                new Entry(owner, d),
                new Entry(owner, e),
                new Entry(owner, f),
                new Entry(owner, g),
                new Entry(owner, h));
        service.execute(in);
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='RENTAL'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(
                        "EXCLUDED", "EXCLUDED", "HELD", "EXCLUDED", "EXCLUDED", "WAITING", "HELD", "EXCLUDED");
        assertThat(db.sql(
                                "select source_item_id from migration_item join item_origin using(item_id) where kind='RENTAL' and reason_code='ITG_RENTAL_MAPPING_UNKNOWN'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("C", "G");
        assertThat(db.sql(
                                "select reason_code from migration_item join item_origin using(item_id) where source_item_id='D'")
                        .query(String.class)
                        .single())
                .isEqualTo("MISSING_FARE");
        assertThat(db.sql(
                                "select reason_code from migration_item join item_origin using(item_id) where source_item_id='E'")
                        .query(String.class)
                        .single())
                .isEqualTo("REMOVED_STATION");
        assertThat(db.sql("select count(*) from exception_case where file_kind='RENTAL'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("R-ITG-05 지갑 중복 충돌과 잘못된 발급 차수 격리")
    void duplicates() {
        var in = input("FINAL", "v2", roster(), 0, false);
        var a = in.files().get(4).rows().getFirst();
        var b = new TreeMap<>(a.values());
        b.put("sourceAmount", "500");
        var c = new TreeMap<>(b);
        c.put("walletSeq", "1".repeat(41));
        rows(in, 4, a, a, new Entry(owner, b), new Entry(owner, c));
        service.execute(in);
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='WALLET'")
                        .query(String.class)
                        .list())
                .containsExactly("HELD");
        assertThat(db.sql("select count(*) from exception_case where file_kind='WALLET'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-08 발급 차수 오류의 회원별 보류와 파일 집계")
    void badSeq() {
        var v = input("ROSTER", "v1", "", 0, false);
        rows(
                v,
                0,
                new Entry(
                        new Owner("SOURCE", "0001", "a".repeat(41)),
                        v.files().getFirst().rows().getFirst().values()));
        assertThat(service.execute(v).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select invalid_rows from migration_file where eligible_rows=0")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-08 번호 없는 결제 보류와 소유자 없는 행의 개인정보 열 검사")
    void missingPayment() {
        var prev = roster();
        var x = input("FINAL", "v2", prev, 0, false);
        var f = new File(
                "PAYMENT",
                "s3://demo-bucket/001/members/final/ORG/v2/B/pay.csv",
                "f".repeat(64),
                1,
                List.of(new Entry(new Owner("SOURCE", "", "01"), Map.of("phone", "bad"))));
        x.files().add(f);
        assertThat(service.execute(x).status()).isEqualTo("HELD");
        var y = input("FINAL", "v3", prev, 0, false);
        y.files()
                .add(new File(
                        "PAYMENT",
                        f.objectRef().replace("v2", "v3"),
                        "b".repeat(64),
                        1,
                        List.of(new Entry(
                                owner,
                                Map.of(
                                        "paidAt",
                                        "2026-01-01T00:00Z",
                                        "paidAmount",
                                        "10",
                                        "paymentStatus",
                                        "PAID",
                                        "legacyPassId",
                                        "P",
                                        "productName",
                                        "권",
                                        "paymentMethod",
                                        "CARD")))));
        assertThat(service.execute(y).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from exception_case where file_kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-08 이전 거부 회원은 정정판에서 다시 접수하지 않는다")
    void refused() {
        var prev = roster();
        var x = input("FINAL", "v2", prev, 0, false);
        for (int index : new int[] {0, 2, 3, 4}) rows(x, index);
        rows(x, 1, new Entry(owner, Map.of("closeReason", "REFUSED")));
        var first = service.execute(change(x, 1, null));
        assertThat(first.status()).isEqualTo("VERIFIED");
        var y = change(input("FINAL", "v3", first.migrationId(), 0, false), 2, "correction");
        assertThatThrownBy(() -> service.execute(y)).hasMessage("ITG_CLOSE_PENDING");
        closeDropped.execute(first.migrationId());
        service.execute(y);
        assertThat(db.sql("select count(*) from migration_member where status='STAGED'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-08 정정판 지갑 대조")
    void correctedWallet() {
        var v = service.execute(input("FINAL", "v2", roster(), 0, false));
        markChecked(v.migrationId());
        var x = change(input("FINAL", "v3", v.migrationId(), 0, false), 2, "correction");
        var b = new TreeMap<>(x.files().get(4).rows().getFirst().values());
        b.put("sourceAmount", "350");
        rows(x, 4, new Entry(owner, b));
        assertThat(service.execute(x).status()).isEqualTo("VERIFIED");
        assertThat(db.sql(
                                "select count(*) from temporary_record t join migration_item i using(import_item_id) where i.status='WAITING' and t.normalized_data->>'sourceAmount'='350'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private void markChecked(String id) {
        db.sql(
                        "update migration set precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id=? and is_current")
                .param(id)
                .update();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "1,0,0,WAITING",
        "1,1,0,EXCLUDED",
        "1,1,1,WAITING",
        "5,0,1,WAITING",
        "5,1,1,EXCLUDED",
        "0,0,blank,EXCLUDED"
    })
    @DisplayName("F-ITG-08 D-RNT-198 한국 날짜 1년·5년 경계와 빈 요금")
    void rentalAge(int years, int days, String fee, String status) {
        var in = input("FINAL", "v2", roster(), 0, false);
        var row = new TreeMap<>(in.files().get(3).rows().getFirst().values());
        var end = db.sql("select (service_opened_at at time zone 'Asia/Seoul')::date from tenant_state")
                .query(java.time.LocalDate.class)
                .single()
                .minusYears(years)
                .minusDays(days)
                .atStartOfDay(java.time.ZoneId.of("Asia/Seoul"))
                .toOffsetDateTime();
        if (years == 5 && days == 1) row.remove("returnStationId");
        row.put("startedAt", end.minusHours(1).toString());
        row.put("endedAt", end.toString());
        row.put("legacyFee", fee.equals("blank") ? " " : fee);
        if (fee.equals("blank")) row.put("legacyFeeUnit", "");
        rows(in, 3, new Entry(owner, row));
        service.execute(in);
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='RENTAL'")
                        .query(String.class)
                        .single())
                .isEqualTo(status);
        if (fee.equals("blank"))
            assertThat(db.sql("select count(*) from migration_item where reason_code='MISSING_FARE'")
                            .query(Integer.class)
                            .single())
                    .isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"FAILED", "409", "503", "CHECKING", "STALE"})
    @DisplayName("F-ITG-08 확정 실패 판만 정정본을 허용한다")
    void failedPrecheck(String result) {
        var id = service.execute(input("FINAL", "v2", roster(), 0, false)).migrationId();
        var next = change(input("FINAL", "v3", id, 0, false), 2, "fix");
        var check = org.mockito.Mockito.when(client.check(org.mockito.ArgumentMatchers.any()));
        if (result.equals("409") || result.equals("503")) {
            check.thenThrow(com.moduta.common.core.error.RemoteCallException.error(
                    "account", Integer.parseInt(result), "ACC_MIGRATION_SCOPE_MISMATCH"));
            assertThatThrownBy(() -> register.execute(id, "demo"))
                    .isInstanceOf(com.moduta.common.core.error.RemoteCallException.class);
        } else {
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("sourceVersion", result.equals("STALE") ? "v1" : "v2")
                    .put("status", result.equals("STALE") ? "FAILED" : result);
            check.thenReturn(root);
            if (result.equals("STALE"))
                assertThatThrownBy(() -> register.execute(id, "demo")).isInstanceOf(IllegalStateException.class);
            else register.execute(id, "demo");
        }
        if (result.equals("409") || result.equals("FAILED"))
            assertThat(service.execute(next).status()).isEqualTo("VERIFIED");
        else assertThatThrownBy(() -> service.execute(next)).hasMessage("ITG_PRECHECK_INCOMPLETE");
    }

    @Autowired
    com.moduta.integration.application.RetentionNotice notices;

    @Test
    @DisplayName("F-ITG-08 검사 대상 없는 마감 명단으로 첫 확정본 접수")
    void emptyRoster() {
        var r = input("ROSTER", "v1", "", 0, false);
        rows(r, 0);
        var first = service.execute(change(r, 1, null));
        var x = input("FINAL", "v2", first.migrationId(), 0, false);
        for (int index : new int[] {0, 2, 3, 4}) rows(x, index);
        assertThat(service.execute(change(x, 1, null)).status()).isEqualTo("VERIFIED");
        org.mockito.Mockito.verifyNoInteractions(client);
    }

    @Test
    @DisplayName("F-ITG-09 마감 명단 검사 실패 후 정정과 보관 기간 전달")
    void recoverRoster() {
        var first = service.execute(input("ROSTER", "v1", "", 0, false));
        org.mockito.Mockito.when(client.check(org.mockito.ArgumentMatchers.any()))
                .thenThrow(com.moduta.common.core.error.RemoteCallException.error(
                        "account", 409, "ACC_MIGRATION_SCOPE_MISMATCH"))
                .thenAnswer(i -> {
                    tools.jackson.databind.JsonNode b = i.getArgument(0);
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .put("status", "DONE")
                            .put("sourceVersion", b.path("sourceVersion").asString())
                            .putArray("duplicates");
                    return root;
                });
        assertThatThrownBy(() -> register.execute(first.migrationId(), "demo"))
                .isInstanceOf(com.moduta.common.core.error.RemoteCallException.class);
        var corrected = service.execute(change(input("ROSTER", "v2", first.migrationId(), 0, false), 2, "fix"));
        assertThat(corrected.status()).isEqualTo("VERIFIED");
        org.mockito.Mockito.when(
                        client.members(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(i -> {
                    tools.jackson.databind.JsonNode b = i.getArgument(1);
                    var root = json.createObjectNode();
                    var member = b.path("members").get(0);
                    var row = root.putObject("data")
                            .putArray("members")
                            .addObject()
                            .put("result", "WAITING")
                            .put("isFirstLoginPending", true)
                            .put("firstAcceptedAt", "2026-12-20T00:00:00Z");
                    for (String key : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq"))
                        row.set(key, member.path(key));
                    return root;
                });
        register.execute(corrected.migrationId(), "demo");
        var last = service.execute(input("FINAL", "v3", corrected.migrationId(), 0, false));
        assertThat(last.status()).isEqualTo("VERIFIED");
        register.execute(last.migrationId(), "demo");
        org.mockito.Mockito.when(client.retentions(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(i -> {
                    tools.jackson.databind.JsonNode b = i.getArgument(0);
                    assertThat(b.path("previousId").asString()).isEqualTo(corrected.migrationId());
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .putArray("members")
                            .addObject()
                            .setAll((tools.jackson.databind.node.ObjectNode)
                                    b.path("members").get(0))
                            .put("result", "APPLIED")
                            .put("finalId", last.migrationId())
                            .put("previousId", corrected.migrationId())
                            .put("sourceVersion", "v3");
                    return root;
                });
        assertThat(notices.send(last.migrationId())).isTrue();
        org.mockito.Mockito.verify(client).retentions(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("F-ITG-07 준비본 발급 차수 검증과 준비본 간 연결")
    void preliminarySequence() {
        var bad = input("PRELIMINARY", "bad", "", 0, false);
        rows(
                bad,
                0,
                new Entry(
                        new Owner("SOURCE", "0001", "x".repeat(41)),
                        bad.files().getFirst().rows().getFirst().values()));
        assertThat(service.execute(bad).status()).isEqualTo("HELD");
        var first = service.execute(input("PRELIMINARY", "ok", "", 0, false));
        assertThat(service.execute(input("PRELIMINARY", "missing", first.migrationId(), 0, false))
                        .status())
                .isEqualTo("HELD");
        assertThat(service.execute(change(input("PRELIMINARY", "next", first.migrationId(), 0, false), 2, "correction"))
                        .status())
                .isEqualTo("PREPARED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"startedAt", "expiresAt"})
    @DisplayName("F-ITG-08 미사용 이용권에 잘못된 시작·만료 시각이 있으면 격리한다")
    void invalidUnusedExpiry(String field) {
        var x = input("FINAL", "v2", roster(), 0, false);
        var pass = new TreeMap<>(x.files().get(2).rows().getFirst().values());
        pass.put(field, "not-a-date");
        rows(x, 2, new Entry(owner, pass));
        service.execute(x);
        assertThat(db.sql("select count(*) from exception_case where file_kind='PASS'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-08 다른 원천의 대여 번호가 충돌하면 먼저 받은 행도 전송하지 않는다")
    void duplicateAcrossSources() {
        var x = input("FINAL", "v2", roster(), 0, false);
        db.sql(
                        "insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused) values('other','ORG','OTHER','MEMBER','1','1','location2',now(),false)")
                .update();
        var other = new Owner("OTHER", "0001", "01");
        var folder = x.files().getFirst().objectRef().replace("members.csv", "");
        x.files()
                .add(new File(
                        "MEMBER",
                        folder + "other.csv",
                        "f".repeat(64),
                        1,
                        List.of(new Entry(
                                other,
                                Map.of(
                                        "memberDataRef",
                                        x.accountManifest().replace("manifest.json", "records/y.json")))),
                        "other"));
        x.files()
                .add(new File(
                        "RENTAL",
                        folder + "ride.csv",
                        "9".repeat(64),
                        1,
                        List.of(new Entry(
                                other, x.files().get(3).rows().getFirst().values())),
                        "other"));
        var first = service.execute(change(x, 3, null));
        assertThat(first.status()).isEqualTo("VERIFIED");
        db.sql(
                        "update migration set precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id=?")
                .param(first.migrationId())
                .update();
        var y = input("FINAL", "v3", first.migrationId(), 0, false);
        for (int i : new int[] {5, 6}) {
            var f = x.files().get(i);
            var values = new TreeMap<>(f.rows().getFirst().values());
            values.replaceAll((k, v) -> v.replace("/v2/", "/v3/"));
            y.files()
                    .add(new File(
                            f.kind(),
                            f.objectRef().replace("/v2/", "/v3/"),
                            f.contentHash(),
                            1,
                            List.of(new Entry(other, values)),
                            "other"));
        }
        Collections.swap(y.files(), 3, 6);
        assertThat(service.execute(change(y, 3, "correction")).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='RENTAL'")
                        .query(String.class)
                        .list())
                .containsExactly("HELD", "HELD");
    }

    @Test
    @DisplayName("F-ITG-08 준비본으로 현재 명단 교체 금지")
    void rejectRosterBypass() {
        var prep = service.execute(input("PRELIMINARY", "v0", "", 0, false));
        var first = service.execute(input("ROSTER", "v1", prep.migrationId(), 0, false));
        assertThat(first.status()).isEqualTo("VERIFIED");
        assertThat(service.execute(input("ROSTER", "v2", prep.migrationId(), 0, false))
                        .status())
                .isEqualTo("HELD");
        assertThat(service.execute(change(input("ROSTER", "v3", first.migrationId(), 0, false), 2, "fix"))
                        .status())
                .isEqualTo("VERIFIED");
    }

    @Test
    @DisplayName("F-ITG-08 지갑 원금 상한 검증")
    void walletLimit() {
        var x = input("FINAL", "v2", roster(), 0, false);
        var a = new TreeMap<>(x.files().get(4).rows().getFirst().values());
        a.put("sourceAmount", "2147483647.9999");
        var b = new TreeMap<>(a);
        b.put("sourceAmount", "2147483648");
        b.put("legacyWalletId", "W2");
        rows(x, 4, new Entry(owner, a), new Entry(owner, b));
        assertThat(service.execute(x).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select status from migration_item join item_origin using(item_id) where kind='WALLET'")
                        .query(String.class)
                        .list())
                .containsExactly("WAITING");
        assertThat(db.sql("select count(*) from exception_case where file_kind='WALLET' and line_no=3")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"NOT_FOUND", "REF_MISMATCH", "WITHDRAWING"})
    @DisplayName("F-ITG-09 정정판 접수와 보류 종료 요청 처리")
    void pendingClose(String reason) {
        var prev = roster();
        var member = db.sql("select member_id from migration_member")
                .query(String.class)
                .single();
        var origin = db.sql("select origin_id from migration_member")
                .query(String.class)
                .single();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at) values('r',?,?,'ACCOUNT',repeat('a',64),'STORED',now(),1,'initial',now(),'WAITING',now())")
                .params(member, origin)
                .update();
        var x = input("FINAL", "v2", prev, 0, false);
        for (int index : new int[] {0, 2, 3, 4}) rows(x, index);
        rows(x, 1, new Entry(owner, Map.of("closeReason", "REFUSED")));
        var first = service.execute(change(x, 1, null));
        boolean deferred = reason.equals("WITHDRAWING");
        org.mockito.Mockito.when(client.close(org.mockito.Mockito.any())).thenAnswer(i -> {
            tools.jackson.databind.JsonNode body = i.getArgument(0);
            var answer = json.createObjectNode();
            var status = db.sql("select attempt_no from transfer_request where purpose='MEMBER_CLOSE'")
                    .query(Integer.class)
                    .single();
            var row = answer.putObject("data").putArray("members").addObject();
            row.setAll((tools.jackson.databind.node.ObjectNode)
                    body.path("members").get(0));
            row.put("result", status > 1 ? "CLOSED" : deferred ? "HELD" : "REJECTED")
                    .put("reason", reason)
                    .put("closeType", "REQUEST_CLOSED")
                    .put("closedAt", "2026-12-30T00:00:00Z");
            return answer;
        });
        closeDropped.execute(first.migrationId());
        var y = input("FINAL", "v3", first.migrationId(), 0, false);
        for (int index : new int[] {0, 2, 3, 4}) rows(y, index);
        var next = service.execute(change(y, 1, "correction"));
        assertThat(next.status()).isEqualTo("VERIFIED");
        closeDropped.execute(next.migrationId());
        assertThat(db.sql("select status from transfer_request where purpose='MEMBER_CLOSE'")
                        .query(String.class)
                        .single())
                .isEqualTo(deferred ? "STORED" : "HELD");
        org.mockito.Mockito.verify(client, org.mockito.Mockito.times(deferred ? 2 : 1))
                .close(org.mockito.Mockito.any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"2147483647,WAITING", "2147483648,HELD", "9223372036854775808,HELD"})
    @DisplayName("F-ITG-08 대여 요금은 수신 서비스의 정수 범위로 제한하고 오류 행만 보류한다")
    void feeRange(String fee, String status) {
        var x = input("FINAL", "v2", roster(), 0, false);
        var rental = new TreeMap<>(x.files().get(3).rows().getFirst().values());
        rental.put("legacyFee", fee);
        rows(x, 3, new Entry(owner, rental));
        assertThat(service.execute(x).status()).isEqualTo("VERIFIED");
        assertThat(db.sql(
                                "select i.status from migration_item i join migration_file f using(file_id) join migration_member m on i.member_id=m.member_id where f.kind='RENTAL' and i.line_no=2")
                        .query(String.class)
                        .single())
                .isEqualTo(status);
        assertThat(db.sql(
                                "select count(*) from migration_item i join migration_file f using(file_id) where f.kind='WALLET' and i.status='WAITING'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @DisplayName("F-ITG-08 정정판에서 만료·환불된 미확정 이용권만 보류한다")
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ACTIVE", "REFUNDED"})
    void correctedLostPass(String status) {
        var first = service.execute(input("FINAL", "v2", roster(), 0, false));
        db.sql(
                        "update migration set precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id=?")
                .param(first.migrationId())
                .update();
        db.sql("update member_origin set user_id='user',is_first_login_pending=false")
                .update();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at,result_ref) select 'r',member_id,origin_id,'ACCOUNT',repeat('a',64),'STORED',now(),1,'initial',now(),'LINKED',now(),'user' from migration_member where migration_id=?")
                .param(first.migrationId())
                .update();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,attempt_no) select 'p',m.member_id,m.origin_id,i.item_id,'r','PASS',repeat('b',64),'UNKNOWN',now(),1 from migration_member m join item_origin i using(origin_id) where m.migration_id=? and i.kind='PASS'")
                .param(first.migrationId())
                .update();
        var x = input("FINAL", "v3", first.migrationId(), 0, false, status, "B");
        var v = new TreeMap<>(x.files().get(2).rows().getFirst().values());
        if (status.equals("ACTIVE")) v.put("expiresAt", x.closed().toString());
        rows(x, 2, new Entry(owner, v));
        var current = service.execute(change(x, 2, "fix"));
        assertThat(db.sql(
                                "select reason_code from migration_item join migration_member using(member_id) join item_origin using(item_id) where migration_id=? and kind='PASS'")
                        .param(current.migrationId())
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_COMPARISON_PENDING");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    @DisplayName("D-PAY-26 환불 누락과 같은 번호의 결제는 행 순서와 무관하게 모두 제외한다")
    void partialRefundDuplicate(boolean reversed) {
        var in = input("FINAL", "v2", roster(), 0, false);
        var paid = Map.of(
                "legacyPaymentId",
                "mixed",
                "paidAt",
                "2026-01-01",
                "paidAmount",
                "100",
                "paymentStatus",
                "PAID",
                "paymentMethod",
                "CARD",
                "productName",
                "ticket");
        var refund = new TreeMap<>(paid);
        refund.put("paymentStatus", "REFUNDED");
        var a = new Entry(owner, paid);
        var b = new Entry(owner, refund);
        in.files()
                .add(new File(
                        "PAYMENT",
                        "s3://demo-bucket/001/members/final/ORG/v2/B/pay.csv",
                        "b".repeat(64),
                        2,
                        reversed ? List.of(b, a) : List.of(a, b)));
        assertThat(service.execute(in).status()).isEqualTo("VERIFIED");
        assertThat(db.sql(
                                "select count(*) from migration_item where status='EXCLUDED' and reason_code='MISSING_REFUND'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(db.sql("select count(*) from item_origin where kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
