package com.moduta.integration.domain;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ITG-05·06·15 승인된 자료별 접수와 반영 결과를 지자체 상태 잠금 안에서 대조한다. */
@Repository
@RequiredArgsConstructor
public class AssetReconciliationRepository {
    private final JdbcClient db;

    // 미접수는 유효한 설정만 확인하되, 접수된 자료는 설정 만료와 관계없이 끝까지 대조한다.
    public boolean complete(String region) {
        return db.sql("""
        with recursive sources as (
          select config_id, legacy_org_id, data_kind,
                 location_ref = ? || '/assets/' || lower(data_kind) || '/' || legacy_org_id as local_path,
                 valid_from<=statement_timestamp() and (valid_until is null or valid_until>statement_timestamp()) as current_config
          from source_config where data_kind in ('DATASET','BEACON','MAPPING')
        ), installations as (
          select r.stage_id,r.validated_data->>'stationId' as station,bool_and(r.status='SUCCESS') as succeeded
          from asset_row r join asset_stage s using(stage_id)
          where s.kind='MAPPING' and r.validated_data->>'action'='설치'
            and nullif(trim(r.validated_data->>'stationId'),'') is not null
          group by r.stage_id,r.validated_data->>'stationId' having count(*)=1
        ), corrections(original, successor) as (
          select previous_id,submission_id from asset_submission where previous_id is not null
          union
          select c.original,a.submission_id from corrections c join asset_submission a on a.previous_id=c.successor
        )
        select exists(select from asset_submission)
          and not exists(select from sources c where c.current_config and (not c.local_path or not exists(
            select from asset_submission a where a.config_id=c.config_id)))
          and not exists(select from exception_case where target_kind='NOTICE'
            and stage_code='ASSET_PERMISSION' and resolved_at is null and notice_expires_at>statement_timestamp())
          and not exists(
            select from asset_submission a left join sources c using(config_id)
            where c.local_path is not true or a.kind<>c.data_kind or a.legacy_org_id<>c.legacy_org_id
              or a.status not in ('COMPLETE','INVALID','HELD')
              or (a.status in ('INVALID','HELD') and not exists(
                  select from corrections x where x.original=a.submission_id))
              or (a.status='HELD' and (
                not exists(select from asset_stage s where s.submission_id=a.submission_id)
                or exists(select from asset_stage s where s.submission_id=a.submission_id
                  and (s.status not in ('FINISHED','SKIPPED') or s.row_count<>(
                    select count(*) from asset_row r where r.stage_id=s.stage_id)))
                or exists(
                  select from asset_stage s join asset_row r using(stage_id)
                  where s.submission_id=a.submission_id and r.status<>'SUCCESS'
                    and (r.status not in ('FAILED','NOT_REGISTERED') or not exists(
                      select from corrections x join asset_stage t on t.submission_id=x.successor
                      join asset_row fixed on fixed.stage_id=t.stage_id
                      where x.original=a.submission_id and t.kind=s.kind
                        and fixed.status='SUCCESS' and fixed.source_key=r.source_key
                      union all
                      select from corrections x join asset_stage t on t.submission_id=x.successor
                      join installations replacement on replacement.stage_id=t.stage_id
                      join installations original on original.stage_id=s.stage_id and original.station=replacement.station
                      where x.original=a.submission_id and s.kind='MAPPING'
                        and r.validated_data->>'action'='설치' and original.station=r.validated_data->>'stationId'
                        and replacement.succeeded))))))
        """).param(region).query(Boolean.class).single();
    }
}
