package com.moduta.rental.regional;

import com.moduta.common.event.ToolArguments;
import com.moduta.rental.regional.application.handover.HandOverRides;
import com.moduta.rental.regional.application.handover.SwitchHandover;
import com.moduta.rental.regional.application.handover.dto.CentralVerification;
import com.moduta.rental.regional.application.handover.dto.HandOverRidesResult;
import com.moduta.rental.regional.application.handover.dto.HandoverSwitch;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand.Action;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * F-RNT-34 중앙 이용 내역 반영(중앙) 철거 전 상세 보존. 담당자가 서비스와 같은 이미지로 한 번 돌리고 끝나는 실행 모드다(D-RNT-229).
 *
 * <pre>{@code
 * java -cp "BOOT-INF/classes:BOOT-INF/lib/*" com.moduta.rental.regional.RideHandoverApplication \
 *     --action=PRESERVE --operator-id={담당자 계정 번호}
 * }</pre>
 *
 * <p>{@code --action}은 {@code PRESERVE}(넘기고 검증), {@code SWITCH}(조회 전환), {@code INVALIDATE}(검증 무효)이고, 뒤의 둘은
 * {@code --verify-round=검증 차수}가 더 필요하다. 받는 값은 서비스와 같다. 끝까지 하지 못하면 예외로 끝나 종료 코드가 0이 아니다.
 *
 * <p>서비스에는 이 빈이 없다. 애너테이션을 붙이지 않고 {@link #run}에서만 등록한다.
 */
@Slf4j
@RequiredArgsConstructor
public class RideHandoverApplication implements ApplicationRunner {

    private static final String PRESERVE = "PRESERVE";
    private static final String OPTIONS = "--action=(PRESERVE|SWITCH|INVALIDATE)"
            + "|--operator-id=[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"
            + "|--verify-round=[1-9][0-9]{0,8}";
    /** 떠 있는 서비스가 할 일은 켜지 않는다. 배포 설정에 다른 값이 있어도 이 값을 쓰게 인자로 넣는다. */
    private static final List<String> SERVICE_WORK_OFF = List.of(
            "--moduta.scheduler.enabled=false",
            "--moduta.kafka.auto-startup=false",
            "--spring.kafka.listener.auto-startup=false");
    /** 로그 한 줄에 적는 대여 번호의 수 */
    private static final int IDS_PER_LINE = 100;

    private final HandOverRides handOverRides;
    private final SwitchHandover switchHandover;

    public static void main(String[] args) {
        run(args);
    }

    static void run(String... args) {
        // 잘못 적은 인자는 DB와 중앙에 붙기 전에 알린다
        Request.of(new DefaultApplicationArguments(args));
        new SpringApplicationBuilder(RentalRegionalApplication.class, RideHandoverApplication.class)
                .web(WebApplicationType.NONE)
                // 화면 API처럼 이 작업이 쓰지 않는 것은 만들지 않는다. 웹 서버가 없으면 만들 수도 없다
                .lazyInitialization(true)
                .run(Stream.concat(Stream.of(args), SERVICE_WORK_OFF.stream()).toArray(String[]::new))
                .close();
    }

    @Override
    public void run(ApplicationArguments arguments) {
        Request request = Request.of(arguments);
        Integer verifyRound = request.verifyRound();
        if (verifyRound == null) {
            report(handOverRides.execute(request.operatorId()));
            return;
        }
        HandoverSwitch result = switchHandover.execute(
                new SwitchHandoverCommand(Action.valueOf(request.action()), verifyRound, request.operatorId()));
        log.info(
                "검증 {}차의 지금 상태입니다. 조회 전환: {}, 전환 시각: {}, 무효로 한 시각: {}",
                verifyRound,
                result.isSwitched(),
                result.switchedAt(),
                result.invalidatedAt());
    }

    private static void report(HandOverRidesResult result) {
        if (!result.unknownStationIds().isEmpty()) {
            log.warn(
                    "station에 없어 이름 없이 넘긴 대여소가 {}곳 있습니다: {}",
                    result.unknownStationIds().size(),
                    result.unknownStationIds());
        }
        CentralVerification verification = result.verification();
        if (verification == null) {
            log.info("이미 조회를 전환한 지자체라 더 넘기거나 검증하지 않았습니다. 다시 하려면 먼저 전환을 되돌리세요");
            return;
        }
        log.info(
                "인수 검증 {}차: 통과 {}, 원본 {}건, 중앙 {}건, 누락 {}건, 불일치 {}건, 조회에 실패한 권한 {}",
                verification.getVerifyRound(),
                verification.isPassed(),
                verification.getSourceCount(),
                verification.getReceivedCount(),
                verification.getMissingCount(),
                verification.getMismatchCount(),
                verification.getFailedRoles());
        if (!verification.isPassed()) {
            logIds("누락", verification.getMissingIds());
            logIds("불일치", verification.getMismatchIds());
            throw new IllegalStateException(
                    "인수 검증 %d차가 통과하지 못했습니다. 조회를 전환하거나 철거하면 안 됩니다".formatted(verification.getVerifyRound()));
        }
    }

    /** 중앙은 종류마다 1,000개(안)까지만 준다. */
    private static void logIds(String kind, @Nullable List<String> rideIds) {
        if (rideIds == null) {
            log.error("{} 번호를 받지 못했습니다. 다시 실행하면 새 차수의 결과를 받습니다", kind);
            return;
        }
        for (int start = 0; start < rideIds.size(); start += IDS_PER_LINE) {
            log.error("{} 번호: {}", kind, rideIds.subList(start, Math.min(start + IDS_PER_LINE, rideIds.size())));
        }
    }

    /** @param verifyRound 보존과 검증이면 없다. 그 차수는 작업이 정한다 */
    private record Request(
            String action, String operatorId, @Nullable Integer verifyRound) {

        static Request of(ApplicationArguments arguments) {
            ToolArguments.check(arguments, OPTIONS);
            String action = single(arguments, "action");
            String operatorId = single(arguments, "operator-id");
            String verifyRound = single(arguments, "verify-round");
            if (action == null || operatorId == null) {
                throw new IllegalArgumentException("--action과 --operator-id를 하나씩 적어야 합니다");
            }
            if (action.equals(PRESERVE) != (verifyRound == null)) {
                throw new IllegalArgumentException("--verify-round는 SWITCH와 INVALIDATE에만 하나 적어야 합니다");
            }
            return new Request(action, operatorId, verifyRound == null ? null : Integer.valueOf(verifyRound));
        }

        private static @Nullable String single(ApplicationArguments arguments, String option) {
            List<String> values = arguments.getOptionValues(option);
            if (values != null && values.size() > 1) {
                throw new IllegalArgumentException("--" + option + "을 두 번 적었습니다");
            }
            return values == null ? null : values.getFirst();
        }
    }
}
