package com.moduta.simulator.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.simulator.api.internal.dto.ApprovePaymentRequest;
import com.moduta.simulator.api.internal.dto.ApprovePaymentResponse;
import com.moduta.simulator.api.internal.dto.CancelPaymentRequest;
import com.moduta.simulator.api.internal.dto.CancelPaymentResponse;
import com.moduta.simulator.api.internal.dto.GetMockCancelResponse;
import com.moduta.simulator.api.internal.dto.GetMockPaymentResponse;
import com.moduta.simulator.api.internal.mapper.InternalPgApiMapper;
import com.moduta.simulator.application.pg.ApprovePayment;
import com.moduta.simulator.application.pg.CancelPayment;
import com.moduta.simulator.application.pg.GetMockCancel;
import com.moduta.simulator.application.pg.GetMockPayment;
import com.moduta.simulator.config.PgProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

/** F-SIM-12 결제 승인·취소 응답, F-SIM-13 거래 조회 응답. payment만 부른다. */
@RestController
@RequestMapping("/internal/simulator/pg")
@AllowedCallers(ServiceModule.PAYMENT)
@RequiredArgsConstructor
public class InternalPgController {

    private final ApprovePayment approvePayment;
    private final CancelPayment cancelPayment;
    private final GetMockPayment getMockPayment;
    private final GetMockCancel getMockCancel;
    private final InternalPgApiMapper mapper;
    private final PgProperties properties;

    /** API-SIM-16 승인 */
    @PostMapping("/approvals")
    public DeferredResult<ResponseEntity<ApiResponse<ApprovePaymentResponse>>> approvePayment(
            @Valid @RequestBody ApprovePaymentRequest request) {
        return respond(approvePayment.execute(mapper.toCommand(request)).map(mapper::toResponse));
    }

    /** API-SIM-17 부분·전체 취소 */
    @PostMapping("/cancellations")
    public DeferredResult<ResponseEntity<ApiResponse<CancelPaymentResponse>>> cancelPayment(
            @Valid @RequestBody CancelPaymentRequest request) {
        return respond(cancelPayment.execute(mapper.toCommand(request)).map(mapper::toResponse));
    }

    /** API-SIM-18 승인 확인 */
    @GetMapping("/approvals/{paymentId}")
    public DeferredResult<ResponseEntity<ApiResponse<GetMockPaymentResponse>>> getMockPayment(
            @PathVariable @Size(max = 40) String paymentId) {
        return respond(getMockPayment.execute(paymentId).map(mapper::toResponse));
    }

    /** API-SIM-19 취소 확인 */
    @GetMapping("/cancellations/{refundId}")
    public DeferredResult<ResponseEntity<ApiResponse<GetMockCancelResponse>>> getMockCancel(
            @PathVariable @Size(max = 40) String refundId) {
        return respond(getMockCancel.execute(refundId).map(mapper::toResponse));
    }

    /**
     * 결과가 없으면 답하지 않는다. 연결을 잡아 두었다가 본문 없는 503으로 닫는다(API 명세서 3장).
     *
     * <p>기능이 끝난 뒤라 DB 연결은 이미 돌려줬고, 비동기 응답이라 기다리는 동안 요청 스레드도 쓰지 않는다.
     */
    private <T> DeferredResult<ResponseEntity<ApiResponse<T>>> respond(Optional<T> response) {
        DeferredResult<ResponseEntity<ApiResponse<T>>> reply =
                new DeferredResult<>(properties.noResponseHold().toMillis());
        response.ifPresentOrElse(
                body -> reply.setResult(ResponseEntity.ok(ApiResponse.of(body))),
                () -> reply.onTimeout(() -> reply.setResult(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .header(HttpHeaders.CONNECTION, "close")
                        .build())));
        return reply;
    }
}
