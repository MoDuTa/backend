package com.moduta.notification.api.me.notice.mapper;

import com.moduta.notification.api.me.notice.dto.NoticeResponse;
import com.moduta.notification.application.notice.dto.NoticeResult;
import org.mapstruct.*;

/** F-NTF-05 공지 게시·열람·삭제 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MeNoticeApiMapper {
    NoticeResponse.Summary summary(NoticeResult result);

    @Mapping(target = "body", expression = "java(java.util.Objects.requireNonNull(result.getBody()))")
    NoticeResponse.Detail detail(NoticeResult result);
}
