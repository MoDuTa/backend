package com.moduta.notification.api.me.inbox.mapper;

import com.moduta.notification.api.me.inbox.dto.InboxResponse;
import com.moduta.notification.application.inbox.dto.InboxResult;
import java.time.*;
import org.mapstruct.*;

/** F-NTF-02 내 알림 확인 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MeInboxApiMapper {
    InboxResponse.Summary summary(InboxResult.Item item);

    InboxResponse.Count count(InboxResult result);

    @Mapping(target = "readAt", source = "result.readAt")
    InboxResponse.Opened opened(InboxResult.Item item, InboxResult result);

    default OffsetDateTime koreanTime(OffsetDateTime value) {
        return value.withOffsetSameInstant(ZoneOffset.ofHours(9));
    }
}
