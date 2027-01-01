package com.moduta.billing.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** 같은 번호로 다른 내용이 왔는지 대조할 해시(ERD 3.7). 값마다 길이를 앞에 붙여 이은 SHA-256의 16진 소문자다. */
public final class ContentHash {

    private ContentHash() {}

    /**
     * 받은 값으로 만든다.
     *
     * @param contents ERD에 적힌 순서의 값. 없는 값도 자리를 지킨다
     */
    public static String of(@Nullable Object... contents) {
        String text = Stream.of(contents).map(ContentHash::text).collect(Collectors.joining());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 값 안에 어떤 글자가 있어도 항목의 경계가 섞이지 않게 UTF-8 바이트 수를 앞에 붙인다. */
    private static String text(@Nullable Object value) {
        if (value == null) {
            return "-";
        }
        // 부르는 쪽이 DB에 저장한 시각을 다시 보내면 나노초가 반올림돼 온다
        String text = value instanceof OffsetDateTime time
                ? time.toInstant().plusNanos(500).truncatedTo(ChronoUnit.MICROS).toString()
                : value.toString();
        return text.getBytes(StandardCharsets.UTF_8).length + ":" + text;
    }
}
