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
    @Autowired
    JdbcClient db;

    @Autowired
    StageMembers service;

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

    @Test
    @DisplayName("준비본과 개인정보 혼입 파일은 회원·거래를 저장하지 않는다")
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
    @DisplayName("진행 중 거래를 보류하고 종료 판을 다시 받아도 같은 회원과 권리를 한 번만 임시 저장한다")
    void finalVersion() {
        var roster = service.execute(input("ROSTER", "v1", "", 0, false));
        assertThat(roster.status()).isEqualTo("VERIFIED");
        assertThat(service.execute(input("FINAL", "v2", roster.migrationId(), 1, false))
                        .reason())
                .isEqualTo("ITG_TRADE_OPEN");
        var data = input("FINAL", "v3", roster.migrationId(), 0, false);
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
        var prior = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
        assertThat(service.execute(input("FINAL", "v2", prior, 0, false, "UNUSED", ""))
                        .status())
                .isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from exception_case where file_kind='PASS' and line_no=2")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("select count(*) from migration_item")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThatThrownBy(() -> service.execute(input("FINAL", "v2", prior, 0, false, "ACTIVE", "B")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("F-ITG-08 만료 이용권은 전송 대상에서 제외")
    void expired() {
        var prior = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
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
        var prior = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
        var in = input("FINAL", "v2", prior, 0, false);
        var paid = Map.of(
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
        refund.put("paymentStatus", "REFUNDED");
        in.files()
                .add(new File(
                        "PAYMENT",
                        "s3://demo-bucket/001/members/final/ORG/v2/B/pay.csv",
                        "b".repeat(64),
                        2,
                        List.of(new Entry(owner, paid), new Entry(owner, refund))));
        assertThat(service.execute(in).status()).isEqualTo("VERIFIED");
        assertThat(db.sql("select count(*) from item_origin where kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("select count(*) from exception_case where file_kind='PAYMENT'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("F-ITG-08 검증된 후속 판만 이전 미전송 임시 자료를 정리한다")
    void retirePrevious() {
        var prior = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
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
}
