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

/**
 * field-ops와 bike가 번호를 붙여 보낸 요청.
 *
 * @param observedAt 스캔하거나 신고한 시각
 * @param contentHash 같은 번호로 다른 내용이 왔는지 대조할 해시(D-RNT-195)
 */
public record ExternalRequest(
        ExternalRequestType type,
        String requestId,
        String bikeNo,
        @Nullable OffsetDateTime observedAt,
        String contentHash) {

    /**
     * 받은 값으로 만든다.
     *
     * @param contents 해시에 넣을 나머지 값. 종류마다 ERD 3.21에 적힌 순서로 넘긴다
     */
    public static ExternalRequest of(
            ExternalRequestType type,
            String requestId,
            String bikeNo,
            @Nullable OffsetDateTime observedAt,
            @Nullable Object... contents) {
        String text = Stream.concat(Stream.of(bikeNo), Stream.of(contents).map(ExternalRequest::text))
                .collect(Collectors.joining("\n"));
        return new ExternalRequest(type, requestId, bikeNo, observedAt, sha256(text));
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

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
