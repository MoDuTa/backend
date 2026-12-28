package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-05 정비센터 등록 */
@Service
@RequiredArgsConstructor
public class RegisterCenter {
    private final JdbcClient jdbc;
    private final IdempotentExecutor idem;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final MaintenanceCenters centers;

    public IdempotentResponse execute(IdempotencyKey key, JsonNode body) {
        BikeNumber.requireRequestKey(key.value());
        var v = centers.parse(body, null);
        String actor = key.actor().id();
        return idem.execute("API-BIK-11", key, v, () -> {
            var first = jdbc.sql(
                            "select center_id,center_snapshot=cast(? as jsonb) and registration_hash=encode(sha256(convert_to(?,'UTF8')),'hex') from center_change where changed_by=? and registration_key=?")
                    .params(json.writeValueAsString(v), centers.registrationInput(v), actor, key.value())
                    .query((rs, i) -> {
                        if (!rs.getBoolean(2)) throw new BusinessException(BIK_KEY_CONFLICT);
                        return rs.getString(1);
                    })
                    .optional();
            String id = first.orElseGet(() -> numbers.nextUuid().toString());
            var center = centers.view(id, 1, v);
            if (first.isEmpty()) {
                jdbc.sql(
                                "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,?,?,?)")
                        .params(id, v.centerName(), v.address(), v.latitude(), v.longitude())
                        .update();
                centers.append(center, v, actor, null, key.value());
            }
            return IdempotentResponse.confirmed(201, ApiResponse.of(center));
        });
    }
}
