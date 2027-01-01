package com.moduta.prediction.domain.mileage;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 받은 대여소별 마일리지 정책(ERD 3.18). 보류되거나 빠진 대여소는 행이 없다. */
@Repository
@RequiredArgsConstructor
public class MileagePolicyRepository {

    private final JdbcClient jdbc;

    public void save(OffsetDateTime baseAt, List<MileagePolicy> policies) {
        jdbc.sql("""
                INSERT INTO mileage_policy
                    (base_at, station_id, is_rent_paid, rent_amount, is_return_paid, return_amount, policy,
                     policy_version, policy_reason)
                SELECT :baseAt, station_id, rent_amount > 0, rent_amount, return_amount > 0, return_amount, policy,
                       policy_version, policy_reason
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:rentAmounts AS integer[]),
                            CAST(:returnAmounts AS integer[]), CAST(:policies AS varchar[]),
                            CAST(:policyVersions AS varchar[]), CAST(:policyReasons AS varchar[]))
                    AS p(station_id, rent_amount, return_amount, policy, policy_version, policy_reason)
                """)
                .param("baseAt", baseAt)
                .param(
                        "stationIds",
                        policies.stream().map(MileagePolicy::stationId).toArray(String[]::new))
                .param(
                        "rentAmounts",
                        policies.stream().map(MileagePolicy::rentAmount).toArray(Integer[]::new))
                .param(
                        "returnAmounts",
                        policies.stream().map(MileagePolicy::returnAmount).toArray(Integer[]::new))
                .param("policies", policies.stream().map(MileagePolicy::policy).toArray(String[]::new))
                .param(
                        "policyVersions",
                        policies.stream().map(MileagePolicy::policyVersion).toArray(String[]::new))
                .param(
                        "policyReasons",
                        policies.stream().map(MileagePolicy::policyReason).toArray(String[]::new))
                .update();
    }

    /** 한 회차에 저장한 대여소별 정책. 보류되거나 빠진 대여소는 들어 있지 않다. */
    public Map<String, MileagePolicy> find(OffsetDateTime baseAt, Collection<String> stationIds) {
        Map<String, MileagePolicy> policies = new HashMap<>();
        jdbc.sql("""
                SELECT station_id, rent_amount, return_amount, policy, policy_version, policy_reason FROM mileage_policy
                WHERE base_at = :baseAt AND station_id = ANY (CAST(:stationIds AS varchar[]))
                """)
                .param("baseAt", baseAt)
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(rs -> {
                    String stationId = rs.getString("station_id");
                    policies.put(
                            stationId,
                            new MileagePolicy(
                                    stationId,
                                    rs.getInt("rent_amount"),
                                    rs.getInt("return_amount"),
                                    rs.getString("policy"),
                                    rs.getString("policy_version"),
                                    rs.getString("policy_reason")));
                });
        return policies;
    }
}
