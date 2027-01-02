package com.moduta.notification.api.central.notice;

import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.idempotency.*;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.central.notice.dto.*;
import com.moduta.notification.api.central.notice.mapper.CentralNoticeApiMapper;
import com.moduta.notification.application.notice.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-NTF-05 공지 게시·열람·삭제 */
@RestController
@RequestMapping("/central/notification/notices")
@RequiredArgsConstructor
public class CentralNoticeController {
    private final PostNotice postNotice;
    private final RemoveNotice removeNotice;
    private final CentralNoticeApiMapper mapper;
    private final IdempotentExecutor idempotent;

    /** API-NTF-13 공지 게시 */
    @PostMapping
    public ResponseEntity<?> post(CurrentUser user, IdempotencyKey key, @Valid @RequestBody PostNoticeRequest request) {
        requireMaster(user);
        var response = idempotent.execute("API-NTF-13", key, request, () -> {
            var result = postNotice.execute(mapper.toCommand(request, user.userId()));
            return IdempotentResponse.confirmed(201, ApiResponse.of(mapper.toResponse(result)));
        });
        return ResponseEntity.status(response.status()).body(response.body());
    }

    /** API-NTF-14 공지 삭제 */
    @DeleteMapping("/{noticeId}")
    public ApiResponse<NoticeWriteResponse.Removed> remove(CurrentUser user, @PathVariable String noticeId) {
        requireMaster(user);
        if (!noticeId.matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            throw NTF_INVALID_REQUEST.failure();
        return ApiResponse.of(mapper.toResponse(removeNotice.execute(noticeId, user.userId())));
    }

    private void requireMaster(CurrentUser user) {
        // RT-GWY-81에서 일반 세션을 확인한다. 세션 종류는 신고 요청에서만 넘어온다.
        if (user.role() != UserRole.CENTRAL_MASTER
                || user.tenantId() != null
                || user.sessionId() == null
                || user.sessionId().isBlank()
                || (user.sessionType() != null && !"NORMAL".equals(user.sessionType())))
            throw NTF_ROLE_NOT_ALLOWED.failure();
        if (user.userId().isBlank() || user.userId().length() > 40) throw NTF_INVALID_REQUEST.failure();
    }
}
