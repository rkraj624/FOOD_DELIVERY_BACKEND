package payments.microservice.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import payments.microservice.dto.*;
import payments.microservice.service.PaymentService;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/payments")
public class PaymentController {
    private final PaymentService service;

    public PaymentController(PaymentService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Initiate an idempotent payment")
    public PaymentResponse initiate(@Valid @RequestBody InitiatePaymentRequest request,
                                    @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.initiate(request, idempotencyKey);
    }

    @GetMapping("/{paymentId}")
    @Operation(summary = "Get payment status and details")
    public PaymentResponse get(@PathVariable UUID paymentId) { return service.get(paymentId); }

    @GetMapping("/order/{orderId}")
    @Operation(summary = "Get payment by order")
    public PaymentResponse getByOrder(@PathVariable UUID orderId) { return service.getByOrder(orderId); }

    @PostMapping("/{paymentId}/confirm")
    @Operation(summary = "Verify a gateway transaction and confirm payment")
    public PaymentResponse confirm(@PathVariable UUID paymentId, @Valid @RequestBody ConfirmPaymentRequest request) {
        return service.confirm(paymentId, request);
    }

    @PostMapping("/{paymentId}/refund")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a full or partial refund")
    public RefundResponse refund(@PathVariable UUID paymentId, @Valid @RequestBody RefundRequest request,
                                 @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.refund(paymentId, request, idempotencyKey);
    }

    @GetMapping("/{paymentId}/refunds")
    @Operation(summary = "List payment refund history")
    public List<RefundResponse> refunds(@PathVariable UUID paymentId) { return service.refunds(paymentId); }

    @PostMapping("/webhooks/{provider}")
    @Operation(summary = "Receive a signed payment gateway webhook")
    public WebhookResponse webhook(@PathVariable String provider,
                                   @RequestHeader(value = "X-Webhook-Signature", required = false) String signature,
                                   @Valid @RequestBody WebhookRequest request) {
        return service.handleWebhook(provider, signature, request);
    }
}
