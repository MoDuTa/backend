package com.moduta.integration.domain;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ITG-05·06·15 승인된 자료별 접수와 반영 결과를 지자체 상태 잠금 안에서 대조한다. */
@Repository
@RequiredArgsConstructor
public class AssetReconciliationRepository {
    private final JdbcClient db;

    // 기관별 설정이 없거나 경로가 맞지 않으면 다른 지역의 자료로 대체하지 않는다.
    private static final String SOURCES = """
        with sources as (
          select config_id,legacy_org_id,data_kind,
                 location_ref = ? || '/assets/' || lower(data_kind) || '/' || legacy_org_id as local_path
          from source_config where data_kind in ('DATASET','BEACON','MAPPING')
            and valid_from<=statement_timestamp() and (valid_until is null or valid_until>statement_timestamp())
        )
        """;

    // 결과 조회 사이에 적용 번호가 바뀌거나 정정본이 도착하면 예전 예약으로 보내지 않는다.
    public boolean lockEligible(String region, String id, long applied) {
        return db.sql(SOURCES + """
          select t.applied_no from tenant_state t
          join asset_submission a on a.submission_id=?
          join sources c on a.config_id=c.config_id
          where t.singleton_id=1 and t.applied_no=? and t.status='ACTIVE'
            and t.decision_flags->>'isAssetRegistrationAllowed'='true'
            and not coalesce(t.scheduled_status='ENDED' and t.scheduled_at<=clock_timestamp(),false)
            and c.local_path and a.legacy_org_id=c.legacy_org_id and a.kind=c.data_kind
            and a.status in ('READY','APPLYING')
            and not exists(select from asset_submission newer where newer.previous_id=a.submission_id)
          for share of t
          """)
                .params(region, id, applied)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    public boolean complete(String region) {
        // 미접수는 게시자의 같은 목록 재통지를 기다린다. 정정된 건은 마지막 제출로 판정한다.
        return db.sql(SOURCES + """
          select exists(select from sources)
            and not exists(select from sources c where not c.local_path or not exists(
              select from asset_submission a where a.config_id=c.config_id
                and a.kind=c.data_kind and a.legacy_org_id=c.legacy_org_id))
            and not exists(select from exception_case where target_kind='NOTICE'
              and stage_code='ASSET_PERMISSION' and resolved_at is null and notice_expires_at>statement_timestamp())
            and not exists(select from sources c join asset_submission a using(config_id)
              where not exists(select from asset_submission newer join sources nc using(config_id) where newer.previous_id=a.submission_id and nc.local_path)
              and (a.status<>'COMPLETE' or a.kind<>c.data_kind or a.legacy_org_id<>c.legacy_org_id))
          """).param(region).query(Boolean.class).single();
    }

    // 원래 작업 번호로 결과부터 확인한다. 유효한 선점과 재시도 간격, 수동 보류는 건드리지 않는다.
    public java.util.List<String> due(String region) {
        return db.sql(SOURCES + """
          select a.submission_id from asset_submission a join sources c using(config_id)
          where c.local_path and c.data_kind=a.kind and c.legacy_org_id=a.legacy_org_id
            and a.status in ('READY','APPLYING')
            and (a.next_attempt_at is null or a.next_attempt_at<=statement_timestamp())
            and not exists(select from asset_submission newer where newer.previous_id=a.submission_id)
          order by a.accepted_at,a.submission_id limit 20
        """).param(region).query(String.class).list();
    }
}
