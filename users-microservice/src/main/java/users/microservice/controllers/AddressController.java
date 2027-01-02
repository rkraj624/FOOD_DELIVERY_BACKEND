package users.microservice.controllers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import users.microservice.dto.AddressRequest;
import users.microservice.dto.AddressResponse;
import users.microservice.dto.ApiResponse;
import users.microservice.dto.PageResponse;
import users.microservice.services.AddressService;

import java.net.URI;
import java.util.UUID;

@Validated
@RestController
@RequestMapping("/v1/users/{userId}/addresses")
public class AddressController {
    private final AddressService addressService;

    public AddressController(AddressService addressService) {
        this.addressService = addressService;
    }

    @GetMapping
    public ApiResponse<PageResponse<AddressResponse>> list(
            @PathVariable UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(addressService.list(userId,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")))));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<AddressResponse>> create(
            @PathVariable UUID userId,
            @Valid @RequestBody AddressRequest request) {
        AddressResponse created = addressService.create(userId, request);
        return ResponseEntity.created(URI.create("/v1/users/" + userId + "/addresses/" + created.id()))
                .body(ApiResponse.success(created));
    }

    @GetMapping("/{addressId}")
    public ApiResponse<AddressResponse> get(@PathVariable UUID userId,
                                            @PathVariable UUID addressId) {
        return ApiResponse.success(addressService.get(userId, addressId));
    }

    @PutMapping("/{addressId}")
    public ApiResponse<AddressResponse> update(@PathVariable UUID userId,
                                               @PathVariable UUID addressId,
                                               @Valid @RequestBody AddressRequest request) {
        return ApiResponse.success(addressService.update(userId, addressId, request));
    }

    @PatchMapping("/{addressId}/default")
    public ApiResponse<AddressResponse> markDefault(@PathVariable UUID userId,
                                                    @PathVariable UUID addressId) {
        return ApiResponse.success(addressService.markDefault(userId, addressId));
    }

    @DeleteMapping("/{addressId}")
    public ResponseEntity<Void> delete(@PathVariable UUID userId,
                                       @PathVariable UUID addressId) {
        addressService.delete(userId, addressId);
        return ResponseEntity.noContent().build();
    }
}


