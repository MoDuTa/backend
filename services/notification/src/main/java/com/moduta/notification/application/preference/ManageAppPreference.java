package com.moduta.notification.application.preference;

import static com.moduta.notification.application.preference.dto.AppPreferenceCommand.Action.*;
import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.notification.application.preference.PreferenceStore.State;
import com.moduta.notification.application.preference.dto.*;
import com.moduta.notification.domain.PushTokenProtection;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-01 알림 수신 설정 */
@Service
@RequiredArgsConstructor
public class ManageAppPreference {
    private final PreferenceStore store;
    private final PushTokenProtection tokens;

    @Transactional
    public AppPreferenceResult execute(AppPreferenceCommand c) {
        if (c.getAction() == VIEW) return result(c, store.read(c), false, null);
        var session = c.getSessionId();
        var expiry = c.getExpiresAt();
        boolean hasSession = session != null && !session.isBlank();
        if ((c.getAction() == SAVE && !hasSession) || (session != null && session.length() > 40))
            throw NTF_INVALID_REQUEST.failure();

        store.lock(c);
        var before = store.read(c);
        if (before.blocked()) throw NTF_SESSION_ENDED.failure();
        if (c.getRevision() <= before.revision()) return result(c, before, false, null);

        boolean denied = "DENIED".equals(c.getOsPermission());
        boolean save = c.getAction() == SAVE;
        boolean validSession =
                hasSession && expiry != null && expiry.isAfter(OffsetDateTime.now(java.time.ZoneOffset.UTC));
        String choice = save ? Objects.requireNonNull(c.getChoice()) : before.choice();
        boolean initiallyDenied = save && denied && choice.equals("ON");
        if (initiallyDenied) choice = "OFF";
        store.save(c, choice);

        var token = c.getPushToken();
        boolean canRegister = !save && choice.equals("ON") && !denied;
        String reason = initiallyDenied ? "OS_PERMISSION_DENIED" : null;
        if (canRegister && validSession && token != null) {
            if (!store.replace(c, tokens.protect(c.getDeviceId(), token))) {
                store.keepCurrentOnly(c, false);
                reason = "SESSION_INFO_MISSING";
            }
        } else {
            store.keepCurrentOnly(c, validSession || (save && expiry == null));
            if (canRegister) reason = validSession ? "TOKEN_UNAVAILABLE" : "SESSION_INFO_MISSING";
        }
        var after = store.read(c);
        if (after.blocked()) throw NTF_SESSION_ENDED.failure();
        return result(c, after, true, reason);
    }

    private AppPreferenceResult result(AppPreferenceCommand c, State state, boolean applied, @Nullable String reason) {
        var until = state.blocked() ? null : state.registeredUntil();
        if (until != null) reason = null;
        else if (reason == null) {
            reason = switch (state.choice()) {
                case "UNSET" -> "CHOICE_UNSET";
                case "OFF" -> "CHOICE_OFF";
                default -> "DENIED".equals(state.permission()) ? "OS_PERMISSION_DENIED" : "NOT_REGISTERED";
            };
        }
        return AppPreferenceResult.builder()
                .deviceId(c.getDeviceId())
                .choice(state.choice())
                .osPermission(state.permission())
                .revision(state.revision())
                .registered(until != null)
                .absoluteExpiresAt(until)
                .unregisteredReason(reason)
                .applied(applied)
                .build();
    }
}
