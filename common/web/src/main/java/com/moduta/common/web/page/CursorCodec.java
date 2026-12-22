package com.moduta.common.web.page;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 다음 쪽을 시작할 정렬 키를 화면이 뜻을 모르는 문자열로 바꾼다.
 *
 * <p>검색 조건을 함께 넘기면 조건을 바꾼 뒤 앞 조건의 커서를 다시 쓴 요청을 거절한다. 커서는 서명하지 않으므로 권한 확인에 쓰지 않는다. 소속 지자체 같은 조건은 커서가 아니라
 * 조회 조건에 넣는다.
 */
public final class CursorCodec {

    private static final String KEY = "k";
    private static final String CONDITIONS = "c";

    private final JsonMapper json;
    private final CommonErrorCodes codes;

    public CursorCodec(JsonMapper json, CommonErrorCodes codes) {
        this.json = json;
        this.codes = codes;
    }

    /**
     * 정렬 키를 커서로 바꾼다.
     *
     * @param key 마지막 줄의 정렬 키. null이면 마지막 쪽이라 null을 돌려준다
     * @param conditions 검색 조건. {@link #decode}에 같은 순서로 넘긴다
     */
    public @Nullable String encode(@Nullable Object key, @Nullable Object... conditions) {
        if (key == null) {
            return null;
        }
        ObjectNode cursor = json.createObjectNode();
        cursor.set(KEY, json.valueToTree(key));
        cursor.put(CONDITIONS, fingerprint(conditions));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(cursor));
    }

    /**
     * 요청이 보낸 커서에서 정렬 키를 꺼낸다. 첫 쪽이라 커서가 없으면 null이다.
     *
     * @throws com.moduta.common.core.error.BusinessException 서버가 준 커서가 아니거나 조건이 바뀌었을 때
     */
    public <K> @Nullable K decode(@Nullable String cursor, Class<K> keyType, @Nullable Object... conditions) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        K key;
        try {
            JsonNode node = json.readTree(Base64.getUrlDecoder().decode(cursor));
            if (!node.path(CONDITIONS).asString("").equals(fingerprint(conditions))) {
                throw codes.exception(CommonError.INVALID_CURSOR);
            }
            key = json.treeToValue(node.path(KEY), keyType);
        } catch (IllegalArgumentException | JacksonException e) {
            throw codes.exception(CommonError.INVALID_CURSOR);
        }
        if (key == null) {
            throw codes.exception(CommonError.INVALID_CURSOR);
        }
        return key;
    }

    private String fingerprint(@Nullable Object... conditions) {
        String text = json.writeValueAsString(Arrays.asList(conditions));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, 9));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
