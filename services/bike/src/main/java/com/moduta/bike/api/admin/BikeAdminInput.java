package com.moduta.bike.api.admin;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.application.ChangeBikeType;
import com.moduta.bike.application.ListBikes;
import com.moduta.common.core.error.BusinessException;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

/** F-BIK-01·02 원본 입력을 제한하고 요청별 오류를 구분한다. */
@Component
class BikeAdminInput {
    private static final Set<String> LIST_PARAMS =
            Set.of("operationStatus", "reasonType", "bikeNo", "bikeType", "cursor", "size");
    private static final Set<String> CHANGE_FIELDS = Set.of("expectedBikeType", "bikeType", "changeReason");
    private static final Set<String> IMMUTABLE_FIELDS = Set.of(
            "bikeId",
            "bikeNo",
            "tenantId",
            "operationStatus",
            "status",
            "reasons",
            "stationId",
            "publicKey",
            "currentPublicKey",
            "previousPublicKey",
            "bikeVersion",
            "deviceId",
            "currentBindingId",
            "blockableBindings",
            "registeredBy",
            "registrationRequestId");

    static ListBikes.Command query(MultiValueMap<String, String> query, boolean central) {
        if (!LIST_PARAMS.containsAll(query.keySet())
                || (central && query.containsKey("bikeType"))
                || query.values().stream().anyMatch(values -> values.size() != 1))
            throw new BusinessException(BIK_INVALID_REQUEST);
        return new ListBikes.Command(
                query.getFirst("operationStatus"),
                query.getFirst("reasonType"),
                query.getFirst("bikeNo"),
                query.getFirst("bikeType"),
                query.getFirst("cursor"),
                query.getFirst("size"));
    }

    @Nullable
    String registration(JsonNode body) {
        if (!body.isObject() || !Set.of("bikeType").containsAll(body.propertyNames())) {
            throw new BusinessException(BIK_INVALID_REQUEST);
        }
        return type(body.path("bikeType"));
    }

    ChangeBikeType.Command change(JsonNode body) {
        if (!body.isObject()) throw new BusinessException(BIK_INVALID_REQUEST);
        if (body.propertyNames().stream().anyMatch(IMMUTABLE_FIELDS::contains)) {
            throw new BusinessException(BIK_IMMUTABLE_FIELD);
        }
        if (!CHANGE_FIELDS.containsAll(body.propertyNames())) throw new BusinessException(BIK_INVALID_REQUEST);
        return new ChangeBikeType.Command(
                text(body.path("expectedBikeType")), type(body.path("bikeType")), text(body.path("changeReason")));
    }

    private static @Nullable String type(JsonNode value) {
        if (!value.isMissingNode() && !value.isNull() && !value.isString()) {
            throw new BusinessException(BIK_INVALID_BIKE_TYPE);
        }
        return value.isString() ? value.asString() : null;
    }

    private static @Nullable String text(JsonNode value) {
        return value.isString() ? value.asString() : null;
    }
}
