package users.microservice.dto;

import java.time.Instant;
import java.util.UUID;

public record UserResponse(
        UUID id,
        String name,
        String email,
        String phoneNumber,
        Instant createdAt,
        Instant updatedAt
) {
}

