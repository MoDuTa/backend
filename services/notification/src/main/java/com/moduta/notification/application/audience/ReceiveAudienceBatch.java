package com.moduta.notification.application.audience;

import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-05 공지 게시·열람·삭제 P1. 확인된 묶음부터 F-NTF-03 알림 저장 및 전송으로 넘긴다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ReceiveAudienceBatch {
    private final AudienceStore store;
    private final DatabaseTime time;
    private final NoticeInbox inbox;
    private final ApplicationEventPublisher events;

    @Transactional
    public void execute(AudienceBatch batch) {
        var notice = store.lock(batch.noticeId()).orElse(null);
        if (notice == null) {
            log.info("중요 공지 대상 저장 중단 noticeId={} reason=NOT_POSTED", batch.noticeId());
            return;
        }
        var now = time.now().atOffset(ZoneOffset.UTC);
        if (!now.isBefore(notice.until())) {
            log.info("중요 공지 대상 저장 중단 noticeId={} reason=EXPIRED", notice.id());
            return;
        }
        if (!notice.postedAt().toInstant().equals(batch.postedAt()))
            throw new UnreadableEventException("대상 요청 게시 시각 불일치");
        var source = store.source(batch).orElseThrow(() -> new UnreadableEventException("요청하지 않은 공지 대상 범위"));
        if (source.total() != null && source.total() != batch.total())
            throw new UnreadableEventException("공지 대상 전체 묶음 수 충돌");

        // 공지·제공처·범위·순번은 PK, 전체 수와 게시 시각은 위에서 대조했다.
        String hash = hash(batch.accounts());
        var saved = store.hash(batch);
        if (saved.isPresent()) {
            if (!saved.get().equals(hash)) throw new UnreadableEventException("같은 번호의 공지 대상 묶음 내용 충돌");
            return;
        }
        store.record(batch, hash, now);
        if (batch.total() == 0) return;
        var members = store.newMembers(batch);
        if (!members.isEmpty()) inbox.save(notice, batch.tenant(), members, now);
        if (batch.total() > 1)
            events.publishEvent(new AudienceRequest.CheckRequested(notice.id(), now, notice.until()));
    }

    private static String hash(List<String> ids) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(String.join(",", ids).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
