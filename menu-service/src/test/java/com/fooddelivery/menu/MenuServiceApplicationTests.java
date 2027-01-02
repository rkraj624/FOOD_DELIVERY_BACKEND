package com.fooddelivery.menu;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class MenuServiceApplicationTests {

    @Autowired
    private JwtDecoder jwtDecoder;

    @Test
    void contextLoadsWithPublicKeyJwtDecoder() {
        assertThat(jwtDecoder).isNotNull();
    }
}
