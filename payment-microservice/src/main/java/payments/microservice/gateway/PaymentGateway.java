package payments.microservice.gateway;

import java.math.BigDecimal;

public interface PaymentGateway {
    GatewayPayment createPayment(BigDecimal amount, String currency, String idempotencyKey);
    boolean verifyPayment(String gatewayTransactionId);
    GatewayRefund processRefund(String gatewayTransactionId, BigDecimal amount, String idempotencyKey);
    boolean verifyWebhook(String provider, String signedPayload, String signature);

    record GatewayPayment(String transactionId) {}
    record GatewayRefund(String refundId) {}
}
