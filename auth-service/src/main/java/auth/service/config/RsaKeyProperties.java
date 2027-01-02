package auth.service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.List;

@ConfigurationProperties(prefix = "rsa")
public record RsaKeyProperties(
        RSAPrivateKey privateKey,
        RSAPublicKey publicKey,
        String keyId,
        List<PreviousKey> previousKeys
) {
    public RsaKeyProperties(RSAPrivateKey privateKey, RSAPublicKey publicKey, String keyId) {
        this(privateKey, publicKey, keyId, List.of());
    }

    @ConstructorBinding
    public RsaKeyProperties {
        if (keyId == null || keyId.isBlank()) {
            keyId = "auth-key-1";
        }
        if (previousKeys == null) {
            previousKeys = List.of();
        }
    }

    public record PreviousKey(String keyId, RSAPublicKey publicKey) {
    }
}
