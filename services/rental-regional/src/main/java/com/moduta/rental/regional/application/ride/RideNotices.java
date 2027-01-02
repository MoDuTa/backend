package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.application.port.NotificationEventPort.Notice;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.lock.DenyReason;
import com.moduta.rental.regional.domain.rental.EventRetention;
import com.moduta.rental.regional.domain.rental.NoticeSentRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 잠금을 판정한 결과와 다가온 기한을 이용자에게 알린다(R-RNT-12). 같은 원인 번호는 한 번만 보낸다. */
@Component
@RequiredArgsConstructor
class RideNotices {

    private static final Duration DONE_VALID = Duration.ofHours(1);

    /** 자전거 앞에 있을 때만 쓸모가 있는 안내라 짧게 둔다. */
    private static final Duration LOCK_VALID = Duration.ofMinutes(5);

    /** 대여마다 한 번만 보내는 알림의 차수 */
    private static final String ONCE = "1";

    private final NoticeSentRepository notices;
    private final NotificationEventPort notifications;

    /**
     * 반납 완료.
     *
     * @param feeAmount 확정 요금. 요금 미확정이면 null
     * @param lockReceivedAt 자리를 다시 잡은 대여면 null. 중앙의 답을 기다린 시간이 섞여 알림 지연을 잴 수 없다
     */
    void sendReturnDone(
            Rental rental,
            RideEnd end,
            @Nullable Integer feeAmount,
            @Nullable OffsetDateTime lockReceivedAt,
            OffsetDateTime judgedAt) {
        int revision = feeAmount == null ? 0 : 1;
        send(
                rental,
                "RETURN_DONE",
                String.valueOf(revision),
                judgedAt.plus(DONE_VALID),
                notice -> notifications.requestReturnDone(notice, end, feeAmount, lockReceivedAt, judgedAt));
    }

    /** 반납 불가 */
    void sendReturnDenied(
            Rental rental, RideEvent event, DenyReason reason, boolean isSessionDiscarded, OffsetDateTime now) {
        send(
                rental,
                "RETURN_DENIED",
                sequenceOf(event),
                now.plus(LOCK_VALID),
                notice -> notifications.requestReturnDenied(notice, reason, isSessionDiscarded, now));
    }

    /** 잠금 미완료 */
    void sendLockIncomplete(Rental rental, RideEvent event, OffsetDateTime now) {
        send(
                rental,
                "LOCK_INCOMPLETE",
                sequenceOf(event),
                now.plus(LOCK_VALID),
                notice -> notifications.requestLockIncomplete(notice, rental.bikeNo(), now));
    }

    /** 종료 15분 전 */
    void sendDueSoon(Rental rental, OffsetDateTime now) {
        send(
                rental,
                "DUE_SOON",
                ONCE,
                rental.dueAt(),
                notice -> notifications.requestDueSoon(notice, rental.dueAt(), now));
    }

    /**
     * 연체 시작. 도난 보류 중이면 그 시각이 돼도 전환되지 않으므로 도난 전환 예정 시각을 비워 보낸다(D-RNT-236).
     *
     * @param convertAt 도난 전환 예정 시각. 보류 중에도 알림의 유효 시각으로 쓴다
     */
    void sendOverdueStarted(Rental rental, OffsetDateTime convertAt, OffsetDateTime now) {
        send(
                rental,
                "OVERDUE_STARTED",
                ONCE,
                convertAt,
                notice -> notifications.requestOverdueStarted(
                        notice, rental.dueAt(), rental.isTheftHold() ? null : convertAt, now));
    }

    /** 도난 전환 30분 전 */
    void sendTheftSoon(Rental rental, OffsetDateTime convertAt, OffsetDateTime now) {
        send(rental, "THEFT_SOON", ONCE, convertAt, notice -> notifications.requestTheftSoon(notice, convertAt, now));
    }

    /**
     * 도난 전환. 신고할 수 있는 동안은 늦게라도 알아야 하므로 신고 마감 시각까지 보낸다(D-RNT-252).
     *
     * @param feeAmount 확정 요금. 요금 미확정이면 null
     */
    void sendTheftConverted(Rental rental, RideEnd end, @Nullable Integer feeAmount, OffsetDateTime now) {
        OffsetDateTime reportableUntil = end.endedAt().plus(EventRetention.REPORT_PERIOD_AFTER_THEFT);
        send(
                rental,
                "THEFT_CONVERTED",
                ONCE,
                reportableUntil,
                notice -> notifications.requestTheftConverted(notice, end, feeAmount, reportableUntil, now));
    }

    /** 잠글 때마다 알리는 알림의 차수. 단말을 교체하면 순번이 다시 시작하므로 단말도 함께 적는다(D-RNT-227). */
    private static String sequenceOf(RideEvent event) {
        return event.ref().eventSeq() + "-" + event.ref().key().shortId();
    }

    private void send(
            Rental rental, String type, String sequence, OffsetDateTime validUntil, Consumer<Notice> request) {
        @Nullable String userId = rental.userId();
        if (userId == null) {
            return;
        }
        String causeId = "%s:%s:%s".formatted(rental.rentalId(), type, sequence);
        if (notices.insertIfAbsent(causeId, type, rental.rentalId(), validUntil) == 1) {
            request.accept(new Notice(causeId, rental.rentalId(), userId, validUntil));
        }
    }
}
