package com.moduta.payment.application.migration;

import static com.moduta.payment.application.migration.MigratedPaymentCommands.migrated;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.refunded;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.domain.migration.TimePrecision;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기존 서비스 결제의 내용 해시. */
class SaveMigratedPaymentCommandTest {

    private static final String CLOSED_AT = "2026-04-24T02:05:15+09:00";

    @Test
    @DisplayName("ERD 3.6 내용 해시는 반영 요청 번호와 지자체 번호를 뺀 값을 적힌 순서로 이어 만든다. 없는 값은 빈 줄이다")
    void hashesInOrder() throws Exception {
        assertThat(refunded("R1", CLOSED_AT, "2026-05-02").build().contentHash())
                .isEqualTo(sha256("""
                U1
                ORG_0001
                SYS_0001
                L-R1
                T00001572
                정기권 365일(2시간)
                40000
                2026-04-23T17:05:15Z
                SECOND
                신용카드
                CARD
                2026-05-01T15:00:00Z
                DATE
                10000"""));
        assertThat(migrated("R1", CLOSED_AT).sourcePassId(null).build().contentHash())
                .isEqualTo(sha256(
                        "U1\nORG_0001\nSYS_0001\nL-R1\n\n정기권 365일(2시간)\n40000\n2026-04-23T17:05:15Z\nSECOND\n신용카드\nCARD"
                                + "\n\n\n"));
    }

    @Test
    @DisplayName("ERD 3.6 시각은 시간대가 달라도 같은 때면 같고, DB에 저장한 자리까지 반올림해 비교한다")
    void normalizesTime() {
        String hash = migrated("R1", "2026-04-24T02:05:15.123457+09:00").build().contentHash();

        assertThat(migrated("R1", "2026-04-23T17:05:15.123457Z").build().contentHash())
                .isEqualTo(hash);
        assertThat(migrated("R1", "2026-04-24T02:05:15.123456500+09:00").build().contentHash())
                .isEqualTo(hash);
        assertThat(migrated("R1", "2026-04-24T02:05:15.123456499+09:00").build().contentHash())
                .isNotEqualTo(hash);
    }

    @Test
    @DisplayName("F-PAY-10 E2 반영 요청 번호와 지자체 번호를 뺀 값은 하나만 달라도 다른 내용이다")
    void differsByAnyValue() {
        SaveMigratedPaymentCommand saved =
                refunded("R1", CLOSED_AT, "2026-05-02").build();
        OffsetDateTime later = OffsetDateTime.parse("2026-05-03T00:00:00+09:00");

        assertThat(List.of(
                        saved.toBuilder().userId("U2").build(),
                        saved.toBuilder().legacyOrgId("ORG_0002").build(),
                        saved.toBuilder().sourceSystemId("SYS_0002").build(),
                        saved.toBuilder().legacyPaymentId("L-R2").build(),
                        saved.toBuilder().sourcePassId(null).build(),
                        saved.toBuilder().productName("정기권 30일").build(),
                        saved.toBuilder().amount(40001).build(),
                        saved.toBuilder()
                                .closedAt(saved.getClosedAt().plusSeconds(1))
                                .build(),
                        saved.toBuilder().closedAtPrecision(TimePrecision.DATE).build(),
                        saved.toBuilder().legacyMethod("카드").build(),
                        saved.toBuilder().methodType("ETC").build(),
                        saved.toBuilder().refundCompletedAt(later).build(),
                        saved.toBuilder()
                                .refundCompletedAtPrecision(TimePrecision.SECOND)
                                .build(),
                        saved.toBuilder().refundAmount(10001).build()))
                .extracting(SaveMigratedPaymentCommand::contentHash)
                .doesNotContain(saved.contentHash())
                .doesNotHaveDuplicates();
        assertThat(saved.toBuilder()
                        .reflectRequestId("R2")
                        .tenantId("015")
                        .build()
                        .contentHash())
                .isEqualTo(saved.contentHash());
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
