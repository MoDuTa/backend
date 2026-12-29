package com.moduta.integration.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moduta.common.core.error.BusinessException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** API-ITG-11. 한 문장의 스냅샷에서 유효 구간, 등록 원천, 승인된 번호의 중복을 판정한다. */
@Service
@RequiredArgsConstructor
public class StationNumbers {
    private final JdbcClient db;
    private final AssetPermission permission;

    public record Result(List<Row> stations) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Row(
            String stationId,
            @Nullable String stationNo,
            @Nullable String sourceSystemId,
            @Nullable String sourceStationId) {}

    public Result execute() {
        try {
            String region = permission.region();
            var rows = db.sql("""
 with live as (
 select a.*,r.validated_data, (r.status='SUCCESS' and r.assigned_id=a.moduta_asset_id
 and s.kind='STATION' and c.source_system_id=a.source_system_id
 and r.validated_data->>'sourceStationId'=a.legacy_asset_id) as registered
 from asset_identity a left join asset_row r using(row_id)
 left join asset_stage s on s.stage_id=r.stage_id
 left join asset_submission b on b.submission_id=s.submission_id
 left join source_config c on c.config_id=b.config_id
 where a.asset_kind='STATION' and a.valid_from<=statement_timestamp()
 and (a.valid_until is null or a.valid_until>statement_timestamp())
 ), candidates as (
 select l.*,count(*) filter(where registered) over(partition by moduta_asset_id) as sources,
 count(*) over(partition by source_system_id,legacy_asset_id) as targets from live l
 ), approved as (
 select f.*,max(effective_at) over(partition by station_identity_id) as latest
 from converted_field f where field_name='stationNo' and station_identity_id is not null
 and approved_at<=statement_timestamp() and effective_at<=statement_timestamp()
 ), revisions as (
 select station_identity_id,case when count(*)=1 then min(converted_value) end as number
 from approved a where effective_at=latest and not exists(
 select 1 from approved x where x.supersedes_field_id=a.field_id and x.station_identity_id=a.station_identity_id)
 group by station_identity_id
 ), chosen as (
 select ids.moduta_asset_id as station,c.source_system_id,c.legacy_asset_id,
 case when rev.station_identity_id is not null then nullif(trim(rev.number),'')
 when :region='001' then substring(c.validated_data->>'stationName' from '^[[:space:]]*0*([1-9][0-9]*)[[:space:]]*[.]')
 when :region='002' then c.legacy_asset_id end as number
 from (select distinct moduta_asset_id from live) ids
 left join candidates c on c.moduta_asset_id=ids.moduta_asset_id and c.registered and c.sources=1 and c.targets=1
 left join revisions rev on rev.station_identity_id=c.identity_id
 )
 select station,case when count(*) over(partition by number)=1 then number end,source_system_id,legacy_asset_id
 from chosen order by station collate "C"
 """)
                    .param("region", region)
                    .query((r, i) -> new Row(r.getString(1), r.getString(2), r.getString(3), r.getString(4)))
                    .list();
            if (rows.stream().anyMatch(r -> !r.stationId.startsWith(region + "-")))
                throw new BusinessException(AssetNotice.Failure.ITG_UNAVAILABLE);
            return new Result(rows);
        } catch (DataAccessException e) {
            throw new BusinessException(AssetNotice.Failure.ITG_UNAVAILABLE);
        }
    }
}
