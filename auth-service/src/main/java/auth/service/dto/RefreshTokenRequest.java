package auth.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefreshTokenRequest {

    @ToString.Exclude
    @NotBlank(message = "Refresh token is required")
    @Size(max = 256, message = "Refresh token must not exceed 256 characters")
    private String refreshToken;
}
