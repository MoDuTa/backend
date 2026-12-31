package com.moduta.notification.api.me.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import lombok.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.*;
import tools.jackson.databind.*;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-NTF-01 알림 수신 설정 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WebPreferenceRequest {
    @JsonProperty("isPopupEnabled")
    @JsonDeserialize(using = StrictBoolean.class)
    private @Nullable Boolean popupEnabled;

    @AssertTrue
    @JsonIgnore
    public boolean isPopupEnabledPresent() {
        return popupEnabled != null;
    }

    public static final class StrictBoolean extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_TRUE) && !parser.hasToken(JsonToken.VALUE_FALSE)) {
                return context.reportInputMismatch(Boolean.class, "true 또는 false가 필요합니다.");
            }
            return parser.getBooleanValue();
        }
    }
}
