package payments.microservice.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
public class MockPaymentGateway implements PaymentGateway {
    private final String webhookSecret;

    public MockPaymentGateway(@Value("${payment.gateway.webhook-secret}") String webhookSecret) {
        this.webhookSecret = webhookSecret;
    }

    @Override
    public GatewayPayment createPayment(BigDecimal amount, String currency, String idempotencyKey) {
        return new GatewayPayment("mock-" + idempotencyKey);
    }

    @Override
    public boolean verifyPayment(String gatewayTransactionId) {
        return gatewayTransactionId != null && gatewayTransactionId.startsWith("mock-");
    }

    @Override
    public GatewayRefund processRefund(String gatewayTransactionId, BigDecimal amount, String idempotencyKey) {
        return new GatewayRefund("mock-refund-" + idempotencyKey);
    }

    @Override
    public boolean verifyWebhook(String provider, String signedPayload, String signature) {
        if (signature == null) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
            byte[] actual = HexFormat.of().parseHex(signature);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException | java.security.GeneralSecurityException exception) {
            return false;
        }
    }
}
