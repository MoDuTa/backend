package com.moduta.tenant.api.internal;

import com.moduta.tenant.application.tenant.RefreshRentalHandover;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import jakarta.servlet.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/** F-TNT-12 정리 확인. 검증 상태·철거 승인 GET에서 인증과 미배포 대조 후 필요한 갱신만 예약한다. */
@Component
public class RentalRefreshAfterResponse implements ServletRequestListener {
    private static final String KEY = RentalRefreshAfterResponse.class.getName();
    private final RefreshRentalHandover refresh;
    private final TaskExecutor executor;

    public RentalRefreshAfterResponse(
            RefreshRentalHandover refresh, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.refresh = refresh;
        this.executor = executor;
    }

    public void schedule(ServletRequest request, RentalHandoverCheck observed) {
        request.setAttribute(KEY, observed);
    }

    @Override
    public void requestDestroyed(ServletRequestEvent event) {
        if (event.getServletRequest().getAttribute(KEY) instanceof RentalHandoverCheck check)
            executor.execute(() -> refresh.execute(check, RefreshRentalHandover.Purpose.AFTER_RESPONSE));
    }
}
