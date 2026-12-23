package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.ListConsoleActionsCommand;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionRepository.Position;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.action.StoredConsoleAction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-05 시뮬레이터 상태 조회(조작 기록). 최근 조작부터 답한다. */
@Service
@RequiredArgsConstructor
public class ListConsoleActions {

    private final ConsoleActionRepository actions;
    private final CursorCodec cursors;
    private final DeviceResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<ConsoleActionResult, String> execute(ListConsoleActionsCommand command) {
        @Nullable ConsoleTargetType type = command.getTargetType();
        @Nullable String targetType = type == null ? null : type.name();
        if (command.getTargetId() != null && targetType == null) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        @Nullable Object[] conditions = {"API-SIM-11", command.getBikeNo(), targetType, command.getTargetId()};
        @Nullable Position before = cursors.decode(command.getCursor(), Position.class, conditions);
        PageSlice<StoredConsoleAction, Position> page = PageSlice.of(
                actions.findRecent(
                        command.getBikeNo(), targetType, command.getTargetId(), before, command.getSize() + 1),
                command.getSize(),
                action -> new Position(action.actedAt(), action.actionId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
