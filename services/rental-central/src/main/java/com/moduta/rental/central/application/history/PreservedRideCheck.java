package com.moduta.rental.central.application.history;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.history.DatePeriod;
import com.moduta.rental.central.domain.history.PreservedRideFilter;
import com.moduta.rental.central.domain.history.RideCheckTarget;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.stereotype.Component;

/**
 * 인수 검증의 권한별 조회. 시민과 관리자가 전환 뒤에 쓸 조회를 이전 지자체 번호로 실행해 본다(D-RNT-201·202).
 *
 * <p>조회를 전환했는지와 1년이 지났는지는 보지 않는다. 대조와 같은 시점의 자료를 읽게 부르는 쪽의 트랜잭션에서 실행한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PreservedRideCheck {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    /** 권한마다 조회해 보는 최대 건수(안) */
    private static final int MAX_CHECKS = 100;
    /** 어느 회원의 것도 아닌 번호. 앞에 지자체 번호를 붙이면 없는 대여 번호다 */
    private static final String NOBODY = "00000000-0000-0000-0000-000000000000";

    private final RideHistoryQueryRepository rides;
    private final DatabaseTime databaseTime;

    HandoverQueryResults check(String tenantId) {
        List<RideCheckTarget> linked = rides.findCheckTargets(tenantId, true, MAX_CHECKS);
        RoleResult citizen = new RoleResult(linked.size(), succeeds("시민 본인", () -> canCitizenRead(tenantId, linked)));

        List<RideCheckTarget> all = rides.findCheckTargets(tenantId, false, MAX_CHECKS);
        // 지자체 관리자와 중앙 관리자는 같은 조회를 쓴다(API-RNT-26·27). 같은 시점이라 두 번 실행해도 결과가 같다
        RoleResult admin = new RoleResult(all.size(), succeeds("관리자", () -> canAdminRead(tenantId, all)));
        return new HandoverQueryResults(citizen, admin, admin);
    }

    /** 본인에게만 보이는지. 조회할 대여가 없으면 없는 번호가 '없음'인지 본다. */
    private boolean canCitizenRead(String tenantId, List<RideCheckTarget> targets) {
        if (rides.findMinePreserved(tenantId, missingRide(tenantId), NOBODY).isPresent()) {
            return false;
        }
        return targets.stream().allMatch(target -> {
            String rideId = target.rideId();
            @Nullable String userId = target.userId();
            if (userId == null
                    || rides.findMinePreserved(tenantId, rideId, userId).isEmpty()
                    || rides.findMinePreserved(tenantId, rideId, NOBODY).isPresent()) {
                return false;
            }
            rides.findReports(rideId);
            return true;
        });
    }

    /** 목록에 있고 상세가 보이는지. 조회할 대여가 없으면 목록이 비고 없는 번호가 '없음'인지 본다. */
    private boolean canAdminRead(String tenantId, List<RideCheckTarget> targets) {
        if (rides.findPreserved(tenantId, missingRide(tenantId)).isPresent()) {
            return false;
        }
        if (targets.isEmpty()) {
            LocalDate today = databaseTime.now().atZone(KOREA).toLocalDate();
            return listIds(tenantId, new DatePeriod(LocalDate.EPOCH, today)).isEmpty();
        }
        Set<LocalDate> startDates = new HashSet<>();
        for (RideCheckTarget target : targets) {
            if (target.startedAt() == null
                    || rides.findPreserved(tenantId, target.rideId()).isEmpty()) {
                return false;
            }
            rides.findFees(target.rideId());
            rides.findReports(target.rideId());
            startDates.add(target.startedAt().atZoneSameInstant(KOREA).toLocalDate());
        }
        // 조회할 대여는 가장 최근에 시작한 것부터 골랐으므로 날짜마다 목록의 첫 쪽에 모두 있어야 한다
        Set<String> listed = new HashSet<>();
        startDates.forEach(date -> listed.addAll(listIds(tenantId, new DatePeriod(date, date))));
        return targets.stream().allMatch(target -> listed.contains(target.rideId()));
    }

    private List<String> listIds(String tenantId, DatePeriod period) {
        return rides.findPreserved(tenantId, new PreservedRideFilter(period, null, null), null, MAX_CHECKS).stream()
                .map(RideHistory::getRideId)
                .toList();
    }

    /** 값을 읽지 못한 것은 실패로 남긴다. DB 오류는 트랜잭션에 더 남길 수 없어 그대로 던진다. */
    private static boolean succeeds(String role, BooleanSupplier check) {
        try {
            return check.getAsBoolean();
        } catch (RuntimeException e) {
            // 저장된 값을 바꾸지 못한 오류도 저장소에서 나오면 이 형식으로 싸여 온다. DB는 정상이다
            if (e instanceof DataAccessException && !(e instanceof InvalidDataAccessApiUsageException)) {
                throw e;
            }
            log.warn("인수 검증의 {} 조회가 실패했습니다", role, e);
            return false;
        }
    }

    private static String missingRide(String tenantId) {
        return tenantId + "-" + NOBODY;
    }
}
