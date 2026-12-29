package com.moduta.tenant.api.central;

import static com.moduta.tenant.domain.TenantError.TNT_INVALID_INPUT;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.tenant.application.tenant.StatusReservations.Action;
import com.moduta.tenant.application.tenant.StatusReservations.Command;
import com.moduta.tenant.application.tenant.StatusReservations.Form;
import java.time.*;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.*;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-TNT-05·06 운영 중지·종료 예정 관리. 기준 버전과 확인 문구는 JSON 자료형까지 대조한다. */
@Mapper(
        nullValueCheckStrategy = org.mapstruct.NullValueCheckStrategy.ALWAYS,
        nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface ReservationMapper {
    record Request(
            @Nullable JsonNode expectedVersion,
            @JsonDeserialize(using = Text.class) @Nullable String reason,
            @JsonDeserialize(using = Text.class) @Nullable String effectiveAt,
            @JsonDeserialize(using = Text.class) @Nullable String documentNo,
            @JsonDeserialize(using = Text.class) @Nullable String receivedOn,
            @JsonDeserialize(using = Text.class) @Nullable String confirmText) {}

    final class Text extends ValueDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) return ctxt.reportInputMismatch(String.class, "문자열이 필요합니다.");
            return p.getString();
        }
    }

    Form form(Request body);

    default Command command(Request body, String id, CurrentUser user, Action action, @Nullable Long reservationNo) {
        return new Command(
                id,
                user.userId(),
                user.role(),
                user.tenantId() == null ? null : user.tenantId().value(),
                action,
                reservationNo,
                form(body));
    }

    default Long version(JsonNode input) {
        if (!input.isIntegralNumber() || !input.canConvertToLong()) throw TNT_INVALID_INPUT.failure();
        return input.longValue();
    }

    default OffsetDateTime effective(String value) {
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeException e) {
            throw TNT_INVALID_INPUT.failure();
        }
    }

    default LocalDate received(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException e) {
            throw TNT_INVALID_INPUT.failure();
        }
    }
}
