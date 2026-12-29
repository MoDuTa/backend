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
    @DisplayName("전송할 수 없는 이용권 상태와 자전거 번호 누락은 임시 저장 전에 보류한다")
    void invalidRights() {
        var prior = service.execute(input("ROSTER", "v1", "", 0, false)).migrationId();
        assertThat(service.execute(input("FINAL", "v2", prior, 0, false, "UNUSED", "B1"))
                        .status())
                .isEqualTo("HELD");
        assertThat(service.execute(input("FINAL", "v3", prior, 0, false, "ACTIVE", ""))
                        .status())
                .isEqualTo("HELD");
        assertThat(db.sql("select count(*) from migration_item")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
