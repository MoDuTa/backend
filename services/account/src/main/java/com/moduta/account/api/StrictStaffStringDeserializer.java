package com.moduta.account.api;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** F-ACC-11~16 관리자·배송기사 계정 관리. 전화번호 등 문자열 입력에서 숫자와 불리언을 거절한다. */
public final class StrictStaffStringDeserializer extends ValueDeserializer<String> {
    @Override
    public String deserialize(JsonParser p, DeserializationContext ctxt) {
        if (!p.hasToken(JsonToken.VALUE_STRING)) return ctxt.reportInputMismatch(String.class, "문자열이 필요합니다.");
        return p.getString();
    }
}
