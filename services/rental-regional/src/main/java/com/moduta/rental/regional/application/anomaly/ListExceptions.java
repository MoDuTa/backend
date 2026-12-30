package com.moduta.rental.regional.application.anomaly;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsCommand;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.ExceptionFilter;
import com.moduta.rental.regional.domain.anomaly.ExceptionItem;
import com.moduta.rental.regional.domain.anomaly.ExceptionKey;
import com.moduta.rental.regional.domain.anomaly.ExceptionQueryRepository;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-15 관리자 예외 목록(목록). 이관된 대여 요청과 이상 건을 생긴 순서로 준다. */
@Service
@RequiredArgsConstructor
public class ListExceptions {

    private final ExceptionAccess access;
    private final ExceptionQueryRepository exceptions;
    private final DatabaseTime databaseTime;
    private final CursorCodec cursors;

    @Transactional(readOnly = true)
    public ListExceptionsResult execute(ListExceptionsCommand command) {
        access.check(command.isCentralMaster(), databaseTime.now().atOffset(ZoneOffset.UTC));
        DatePeriod period = DatePeriod.ofOpen(command.getFrom(), command.getTo());
        if (!period.isValid()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        Object[] conditions = {
            "API-RNT-18",
            command.getKind(),
            command.getAnomalyType(),
            command.getStatus(),
            command.getFrom(),
            command.getTo()
        };
        ExceptionKey after = cursors.decode(command.getCursor(), ExceptionKey.class, conditions);

        PageSlice<ExceptionItem, ExceptionKey> page = PageSlice.of(
                exceptions.find(
                        new ExceptionFilter(
                                command.getKind(),
                                command.getAnomalyType(),
                                command.getStatus(),
                                period.startsAt(),
                                period.endsBefore()),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                item -> new ExceptionKey(item.getOccurredAt(), item.getExceptionId()));
        return new ListExceptionsResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }
}
