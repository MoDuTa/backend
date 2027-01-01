package com.moduta.rental.regional.application.watch;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.domain.bike.BikeSignalRepository;
import com.moduta.rental.regional.domain.outage.CommOutage;
import com.moduta.rental.regional.domain.outage.CommOutageRepository;
import com.moduta.rental.regional.domain.outage.LteSilence;
import com.moduta.rental.regional.domain.rental.NoticeSentRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 지자체 통신 장애를 판정한다(F-RNT-20 1단계). 시작을 남긴 쪽만 ROOT와 지자체 관리자에게 알린다.
 *
 * <p>자동 분실과 LTE 이상 지정이 각자 시작하기 전에 부른다. rental이 멈췄다 켜진 직후에는 모든 자전거가 끊긴 것으로 보이므로, 판정하지 못했으면 둘 다 하지
 * 않아야 한다(D-RNT-242).
 */
@Component
@RequiredArgsConstructor
class CommOutages {

    /** 마지막 LTE 수신 뒤 이만큼 지나면 끊긴 것이다(기능명세서 0.5, D-RNT-88) */
    static final Duration LTE_SILENT_AFTER = Duration.ofMinutes(25);

    private static final Duration NOTICE_VALID = Duration.ofHours(24);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final BikeSignalRepository signals;
    private final CommOutageRepository outages;
    private final NoticeSentRepository notices;
    private final NotificationEventPort notifications;
    private final OpsAlertEventPort alerts;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** @return 지금 통신 장애 중인지 */
    boolean judge() {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            outages.lockJudgement();
            OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
            LteSilence silence = signals.countLteSilence(now.minus(LTE_SILENT_AFTER));
            if (outages.isOngoing()) {
                if (silence.isOutageEnded()) {
                    outages.endIfOngoing(now);
                    return false;
                }
                return true;
            }
            if (!silence.isOutageStarted()) {
                return false;
            }
            outages.startIfAbsent(Objects.requireNonNull(silence.latestSince()), silence.silentCount())
                    .ifPresent(outage -> notifyStarted(outage, now));
            return true;
        }));
    }

    private void notifyStarted(CommOutage outage, OffsetDateTime now) {
        String startedAt =
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(outage.startedAt().atZoneSameInstant(KOREA));
        String causeId = names.tenantId().orElseThrow().value() + ":" + startedAt;
        OffsetDateTime validUntil = now.plus(NOTICE_VALID);
        if (notices.insertIfAbsent(causeId, "COMM_OUTAGE", null, validUntil) == 1) {
            notifications.requestCommOutage(causeId, outage, validUntil, now);
        }
        alerts.requestCommOutage(outage, now);
    }
}
