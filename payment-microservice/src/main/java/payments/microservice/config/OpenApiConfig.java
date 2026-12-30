package payments.microservice.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI paymentOpenApi() {
        return new OpenAPI().info(new Info().title("Payment Service API").version("v1")
                .description("Payment initiation, confirmation, refund, and signed webhook APIs."));
    }
}
