package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ITG-04·13 API-ITG-11 대여소 번호 정정의 근거·적용 시각과 대체 관계. */
@IntegrationTest
@SpringBootTest
class StationNumberRevisionTest {
    @Autowired
    JdbcClient db;

    @BeforeEach
    void seed() {
        db.sql("""
                INSERT INTO source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,
                    mapping_version,location_ref,valid_from,is_number_reused)
                VALUES ('config','ORG','SOURCE','PUBLIC','1','1','location',now(),false)
                """).update();
        db.sql("""
                INSERT INTO conversion(conversion_id,bundle_id,source_version,config_id,source_ref,as_of,region_ref,mapping_version,status)
                VALUES ('c','bundle','v1','config','original',now(),'region','1','READY')
                """).update();
        db.sql("""
                INSERT INTO asset_identity(identity_id,source_system_id,asset_kind,legacy_asset_id,moduta_asset_id,
                    valid_from,mapping_version,evidence_ref)
                VALUES ('a','SOURCE','STATION','one','one','2025-01-01','1','e1'),
                       ('b','SOURCE','STATION','two','two','2025-01-01','1','e2')
                """).update();
    }

    private void revise(
            String field,
            @Nullable String station,
            @Nullable String from,
            @Nullable String approved,
            @Nullable String replaces) {
        db.sql("""
                INSERT INTO converted_field(field_id,conversion_id,line_no,field_name,source_ref,converted_value,disposition,
                    station_identity_id,effective_at,approved_at,supersedes_field_id)
                VALUES (:id,'c',1,'stationNo',:id,:id,'EXISTING',:station,cast(:fromTime as timestamptz),
                    cast(:approval as timestamptz),:previous)
                """)
                .param("id", field)
                .param("station", station)
                .param("fromTime", from)
                .param("approval", approved)
                .param("previous", replaces)
                .update();
    }

    // API 구현 전, ERD 3.11의 선택 예시를 저장된 근거만으로 재현한다.
    private Optional<String> number(String when) {
        return db.sql("""
                WITH approved AS (
                    SELECT * FROM converted_field WHERE station_identity_id='a'
                     AND effective_at<=cast(:at as timestamptz) AND approved_at<=cast(:at as timestamptz)
                )
                SELECT min(c.converted_value) FROM approved c
                 WHERE c.effective_at=(SELECT max(effective_at) FROM approved)
                   AND NOT EXISTS (SELECT 1 FROM approved s WHERE s.supersedes_field_id=c.field_id)
                 HAVING count(*)=1
                """)
                .param("at", "2026-12-24 " + when + "+09")
                .query(String.class)
                .optional();
    }

    @Test
    @DisplayName("F-ITG-04·13 적용 시각과 대체 승인 시각을 포함하고 미승인 및 복수 후보를 구분한다")
    void boundary() {
        revise("101", "a", "2026-12-24 09:00+09", "2026-12-24 09:00+09", null);
        revise("102", "a", "2026-12-24 10:00+09", "2026-12-24 09:55+09", null);
        revise("103", "a", "2026-12-24 10:00+09", "2026-12-24 10:05+09", "102");
        revise("104", "a", "2026-12-24 10:00+09", null, "103");
        revise("105", "b", "2026-12-24 10:00+09", "2026-12-24 10:00+09", null);
        assertThat(number("09:59")).contains("101");
        assertThat(number("10:00")).contains("102");
        assertThat(number("10:05")).contains("103");
        revise("106", "a", "2026-12-24 10:00+09", "2026-12-24 10:06+09", null);
        assertThat(number("10:06")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"other", "time", "self", "unknown", "noStation", "noTime"})
    @DisplayName("F-ITG-13 잘못된 대체 관계와 불완전한 번호 정정을 거절한다")
    void rejectsInvalidRevision(String kind) {
        String time = "2026-12-24 10:00+09";
        revise("old", "a", time, time, null);
        String station = switch (kind) {
            case "other" -> "b";
            case "unknown" -> "missing";
            case "noStation" -> null;
            default -> "a";
        };
        String effective = switch (kind) {
            case "time" -> "2026-12-24 10:01+09";
            case "noTime" -> null;
            default -> time;
        };
        assertThatThrownBy(() -> revise("new", station, effective, time, kind.equals("self") ? "new" : "old"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(number("10:00")).contains("old");
    }

    @Autowired
    com.moduta.integration.application.ConvertStations convert;

    @Test
    @DisplayName("F-ITG-13 같은 원본을 두 번 확인해도 변환 번호와 기등록 제외 근거가 한 번만 저장된다")
    void conversion() {
        var source = new com.moduta.integration.application.ConvertStations.Source(
                "config",
                "file",
                "v2",
                "bundle2",
                java.time.OffsetDateTime.parse("2026-01-01T00:00:00Z"),
                "approved",
                "1");
        var rows = java.util.List.of(new com.moduta.integration.application.PublicStations.Input(
                "1100000000", "SEOUL", java.util.Map.of("stationId", "one"), java.util.Map.of(), false));
        db.sql("update asset_identity set valid_from=now()-interval '1 day' where legacy_asset_id='one'")
                .update();
        assertThatThrownBy(() -> convert.execute(source, rows, java.util.Set.of()))
                .isInstanceOf(IllegalStateException.class);
        db.sql(
                        "insert into tenant_state(status,decision_flags,applied_no,applied_at,change_no,checked_at) values('PAUSED',jsonb_build_object('isAssetRegistrationAllowed',true),1,now(),1,now())")
                .update();
        var result = convert.execute(source, rows, java.util.Set.of());
        assertThat(result.status()).isEqualTo("NO_NEW");
        db.sql("update asset_identity set valid_until=now() where legacy_asset_id='one'")
                .update();
        db.sql(
                        "update tenant_state set status='ACTIVE',scheduled_status='PAUSED',scheduled_at=now()-interval '1 hour',reservation_no=2,change_no=2,scheduled_flags=decision_flags")
                .update();
        assertThat(convert.execute(source, rows, java.util.Set.of()).conversionId())
                .isEqualTo(result.conversionId());
        assertThat(db.sql(
                                "select disposition from converted_field where conversion_id=? and field_name='sourceStationId' and source_value='one' and converted_value is not null")
                        .param(result.conversionId())
                        .query(String.class)
                        .single())
                .isEqualTo("EXISTING");
    }
}
