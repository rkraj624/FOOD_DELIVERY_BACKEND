package users.microservice.dto;

import users.microservice.model.AddressLabel;

import java.util.UUID;

public record AddressResponse(
        UUID id,
        String labelName,
        AddressLabel label,
        String street,
        String city,
        String state,
        String postalCode,
        String country,
        boolean defaultAddress
) {
}

