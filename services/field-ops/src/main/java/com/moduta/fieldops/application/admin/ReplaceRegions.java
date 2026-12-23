package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_REGION_DUPLICATED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import com.moduta.fieldops.application.port.AreaSource;
import com.moduta.fieldops.domain.area.AreaTable.Region;
import com.moduta.fieldops.domain.area.AreaTable.Selection;
import com.moduta.fieldops.domain.area.StationTransfers;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-01 권역 전체 교체. STN-18을 끝까지 받은 뒤에만 쓰기 잠금을 잡는다. */
@Service
@RequiredArgsConstructor
public class ReplaceRegions {
    private final JdbcClient jdbc;
    private final CenterAssignments centers;
    private final StationTransfers transfers;
    private final AssignmentAudit audit;
    private final AreaSource source;
    private final TransactionTemplate transaction;

    public Saved execute(String id, List<Selection> input, String actor) {
        centers.get(id, false);
        var regions = source.read().validate(input);
        return Objects.requireNonNull(transaction.execute(tx -> save(id, regions, actor)));
    }

    private Saved save(String id, List<Region> regions, String actor) {
        transfers.lockRegions(true);
        centers.get(id, true);
        var previous = centers.regions(id);
        int released = 0;
        if (!previous.equals(regions)) {
            // 목적지가 지워진 뒤에는 이전 센터에 남은 이관 대기 대여소를 찾을 수 없다.
            var affected = new TreeSet<>(lockStations(id));
            jdbc.sql("delete from center_region where center_id=?").param(id).update();
            jdbc.sql("""
                    delete from region_district d where not exists
                    (select 1 from center_region r where r.district_code=d.district_code)
                    """).update();
            for (var region : regions) insert(id, region);
            affected.addAll(lockStations(id));
            var stations = List.copyOf(affected);
            for (int i = 0; i < stations.size(); i += 500) {
                released += transfers.refresh(stations.subList(i, Math.min(i + 500, stations.size())), actor);
            }
            audit.record(actor, "REGIONS", id, previous, regions);
        }
        var pending = jdbc.sql("""
                select s.station_id from station_copy s join station_destination d using(station_id)
                where (s.center_id=:id or d.destination=:id) and s.is_transfer_pending order by s.station_id
                """).param("id", id).query(String.class).list();
        int count = jdbc.sql("select count(*) from station_copy where center_id=?")
                .param(id)
                .query(Integer.class)
                .single();
        return new Saved(id, regions, count, pending, released);
    }

    private List<String> lockStations(String id) {
        return jdbc.sql("""
                select s.station_id from station_copy s join station_destination d using(station_id)
                where (s.center_id=:id or d.destination=:id)
                and (s.center_id is distinct from d.destination or s.is_transfer_pending)
                order by s.station_id for update of s
                """).param("id", id).query(String.class).list();
    }

    private void insert(String id, Region region) {
        jdbc.sql("insert into region_district(district_code,assign_level) values(?,?) on conflict do nothing")
                .params(region.districtCode(), region.regionLevel())
                .update();
        int added = jdbc.sql("""
                insert into center_region(region_code,region_level,district_code,center_id)
                select ?,assign_level,district_code,? from region_district where district_code=? and assign_level=?
                on conflict(region_code) do nothing
                """)
                .params(region.regionCode(), id, region.districtCode(), region.regionLevel())
                .update();
        if (added != 1) throw new BusinessException(FOP_REGION_DUPLICATED);
    }
}
