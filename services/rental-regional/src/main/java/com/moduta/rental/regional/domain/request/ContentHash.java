package com.moduta.rental.regional.domain.request;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** 같은 번호로 다른 내용이 왔는지 대조할 해시(D-RNT-195). 값을 줄바꿈으로 이은 SHA-256의 16진 소문자다. */
public final class ContentHash {

    private ContentHash() {}

    /**
     * 받은 값으로 만든다.
     *
     * @param contents ERD에 적힌 순서의 값. 없는 값은 빈 줄로 들어간다
     */
    public static String of(@Nullable Object... contents) {
        String text = Stream.of(contents).map(ContentHash::text).collect(Collectors.joining("\n"));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        // 부르는 쪽이 DB에 저장한 시각을 다시 보내면 나노초가 반올림돼 온다
        return value instanceof OffsetDateTime time
                ? time.toInstant().plusNanos(500).truncatedTo(ChronoUnit.MICROS).toString()
                : value.toString();
    }
}
