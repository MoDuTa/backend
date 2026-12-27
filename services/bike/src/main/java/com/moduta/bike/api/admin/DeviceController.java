package com.moduta.bike.api.admin;

import static com.moduta.bike.domain.BikeError.BIK_INVALID_REQUEST;

import com.moduta.bike.application.BindBikeDevice;
import com.moduta.bike.application.BlockBikeDevice;
import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.DeviceBindings.Block;
import com.moduta.bike.domain.DeviceBindings.Change;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.web.user.CurrentUser;
import java.util.Base64;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-BIK-03 단말 연결·교체와 사고 단말 단독 차단. */
@RestController
@RequestMapping("/admin/bike/bikes/{bikeNo}")
@RequiredArgsConstructor
public class DeviceController {
    private final BikeAccess access;
    private final BindBikeDevice bind;
    private final BlockBikeDevice block;

    @PostMapping("/device-bindings")
    public ResponseEntity<?> bind(
            CurrentUser user, IdempotencyKey key, @PathVariable String bikeNo, @RequestBody JsonNode body) {
        access.local(user);
        var kind = text(body, "changeKind");
        boolean initial = kind.equals("INITIAL");
        if (!Set.of("INITIAL", "REPLACE", "LOST", "STOLEN").contains(kind)
                || !body.path("configured").isBoolean()
                || body.size() != (initial ? 4 : 6)) throw new BusinessException(BIK_INVALID_REQUEST);
        String device = text(body, "deviceId");
        if (device.length() > 40
                || device.codePoints()
                        .anyMatch(c ->
                                Character.isSpaceChar(c) || Character.isWhitespace(c) || Character.isISOControl(c)))
            throw new BusinessException(BIK_INVALID_REQUEST);
        String publicKey = text(body, "devicePublicKey");
        requireKey(publicKey);
        String expected = null;
        String reason = null;
        if (!initial) {
            expected = text(body, "expectedBindingId");
            BikeNumber.requireRequestKey(expected);
            reason = text(body, "changeReason");
        }
        var result = bind.execute(
                key,
                new Change(bikeNo, device, publicKey, kind, reason, expected),
                body.path("configured").asBoolean());
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PostMapping("/device-blocks")
    public ResponseEntity<?> block(
            CurrentUser user, IdempotencyKey key, @PathVariable String bikeNo, @RequestBody JsonNode body) {
        access.local(user);
        String binding = text(body, "bindingId");
        BikeNumber.requireRequestKey(binding);
        String kind = text(body, "incidentKind");
        if (body.size() != 2 || !Set.of("LOST", "STOLEN").contains(kind))
            throw new BusinessException(BIK_INVALID_REQUEST);
        var result = block.execute(key, new Block(bikeNo, binding, kind));
        return ResponseEntity.status(result.status()).body(result.body());
    }

    private static String text(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isString()
                || value.asString().codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || value.asString().indexOf(0) >= 0) throw new BusinessException(BIK_INVALID_REQUEST);
        return value.asString();
    }

    private static void requireKey(String value) {
        if (value.length() != 44) throw new BusinessException(BIK_INVALID_REQUEST);
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            if (bytes.length != 32 || !Base64.getEncoder().encodeToString(bytes).equals(value))
                throw new BusinessException(BIK_INVALID_REQUEST);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(BIK_INVALID_REQUEST);
        }
    }
}
