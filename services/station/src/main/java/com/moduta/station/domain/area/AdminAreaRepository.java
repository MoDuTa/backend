package com.moduta.station.domain.area;

import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-11 사본 대조용 조회. 대여소 연결이나 활성 여부로 관할표를 줄이지 않는다. */
@Repository
@RequiredArgsConstructor
public class AdminAreaRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 갱신 시각만 달라진 동일 자료는 허용한다. 전체 표의 코드·명칭·활성 여부가 바뀌면 이어 읽을 수 없다. */
    public Optional<String> contentDigest() {
        return jdbc.sql("""
                SELECT encode(sha256(convert_to(
                    jsonb_agg(jsonb_build_array(district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                              ORDER BY district_code, admin_dong_code)::text, 'UTF8')), 'hex')
                  FROM admin_area
                HAVING count(*) > 0
                """).query(String.class).optional();
    }

    public List<AdminArea> list(@Nullable String after, int limit) {
        return jdbc.sql("""
                SELECT district_code, admin_dong_code, district_name, admin_dong_name, is_active
                  FROM admin_area
                 WHERE (district_code, admin_dong_code) > (:district, :dong)
                 ORDER BY district_code, admin_dong_code LIMIT :limit
                """)
                .param("district", after == null ? "" : after.substring(0, 5))
                .param("dong", after == null ? "" : after.substring(5))
                .param("limit", limit)
                .query((rs, row) -> new AdminArea(
                        rs.getString("district_code"),
                        rs.getString("admin_dong_code"),
                        rs.getString("district_name"),
                        rs.getString("admin_dong_name"),
                        rs.getBoolean("is_active")))
                .list();
    }

    /** 같은 지역의 동시 적재를 직렬화한다. 기존 대여소가 참조하는 조합도 비활성으로 남긴다. */
    public void replace(List<AdminArea> rows) {
        jdbc.sql("LOCK TABLE admin_area IN SHARE ROW EXCLUSIVE MODE").update();
        jdbc.sql("""
                WITH incoming AS (
                    SELECT "districtCode" AS district_code, "adminDongCode" AS admin_dong_code,
                           "districtName" AS district_name, "adminDongName" AS admin_dong_name, active AS is_active
                      FROM jsonb_to_recordset(CAST(:rows AS jsonb))
                        AS a("districtCode" text, "adminDongCode" text, "districtName" text, "adminDongName" text, active boolean)
                ), deactivated AS (
                    UPDATE admin_area a SET is_active = false
                     WHERE a.is_active AND NOT EXISTS (
                         SELECT 1 FROM incoming i WHERE (i.district_code, i.admin_dong_code) = (a.district_code, a.admin_dong_code))
                )
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                SELECT district_code, admin_dong_code, district_name, admin_dong_name, is_active FROM incoming
                ON CONFLICT (district_code, admin_dong_code) DO UPDATE
                   SET district_name = EXCLUDED.district_name, admin_dong_name = EXCLUDED.admin_dong_name,
                       is_active = EXCLUDED.is_active
                 WHERE (admin_area.district_name, admin_area.admin_dong_name, admin_area.is_active)
                       IS DISTINCT FROM (EXCLUDED.district_name, EXCLUDED.admin_dong_name, EXCLUDED.is_active)
                """).param("rows", json.writeValueAsString(rows)).update();
    }
}
