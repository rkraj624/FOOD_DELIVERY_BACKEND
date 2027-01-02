package cart.service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class RestClientConfig {

    @Bean
    public RestClient menuServiceRestClient(RestClient.Builder builder, AppProperties appProperties) {
        AppProperties.MenuService menuProps = appProperties.getMenuService();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(menuProps.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(menuProps.getReadTimeoutMs()));
        return builder
                .baseUrl(menuProps.getBaseUrl())
                .requestFactory(factory)
                .build();
    }
}
