package com.moduta.payment.api.internal.dto;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * 시간대가 있는 ISO 8601 문자열만 시각으로 받는다.
 *
 * <p>Jackson은 숫자도 1970년부터의 초로 읽는다. 밀리초를 보내면 먼 미래의 시각이 되는데, 저장한 뒤 고칠 수 없는 값이라 받을 때 거절한다.
 */
class IsoDateTimeDeserializer extends ValueDeserializer<OffsetDateTime> {

    @Override
    public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return (OffsetDateTime) context.handleUnexpectedToken(OffsetDateTime.class, parser);
        }
        String text = parser.getString();
        try {
            return OffsetDateTime.parse(text);
        } catch (DateTimeException e) {
            throw context.weirdStringException(text, OffsetDateTime.class, "ISO 8601이 아닙니다");
        }
    }
}
