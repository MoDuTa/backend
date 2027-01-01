package com.moduta.notification.api.central.notice.mapper;

import com.moduta.notification.api.central.notice.dto.*;
import com.moduta.notification.application.notice.dto.*;
import org.mapstruct.*;

/** F-NTF-05 공지 게시·열람·삭제 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralNoticeApiMapper {
    default PostNoticeCommand toCommand(PostNoticeRequest request, String postedBy) {
        var audience = request.getAudience();
        return PostNoticeCommand.builder()
                .postedBy(postedBy)
                .noticeType(request.getNoticeType())
                .title(request.getTitle())
                .body(request.getBody())
                .sendValidUntil(request.getSendValidUntil())
                .tenantIds(audience == null ? null : audience.getTenantIds())
                .roles(audience == null ? null : audience.getRoles())
                .sources(audience == null ? null : audience.getSources())
                .build();
    }

    NoticeWriteResponse.Posted toResponse(NoticeWriteResult.Posted result);

    NoticeWriteResponse.Removed toResponse(NoticeWriteResult.Removed result);
}
