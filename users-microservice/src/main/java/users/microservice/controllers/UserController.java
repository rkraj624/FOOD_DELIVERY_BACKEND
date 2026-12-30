package users.microservice.controllers;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import users.microservice.dto.ApiResponse;
import users.microservice.dto.RegisterRequest;
import users.microservice.dto.UpdateProfileRequest;
import users.microservice.dto.UserResponse;
import users.microservice.services.UserService;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/v1/users")
public class UserController {
    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<UserResponse>> registerUser(@Valid @RequestBody RegisterRequest request) {
        UserResponse result = userService.register(request);
        return ResponseEntity.created(URI.create("/v1/users/" + result.id()))
                .body(ApiResponse.success(result));
    }

    @GetMapping("/{userId}")
    public ApiResponse<UserResponse> getProfile(@PathVariable UUID userId) {
        return ApiResponse.success(userService.getProfile(userId));
    }

    @PutMapping("/{userId}")
    public ApiResponse<UserResponse> updateProfile(@PathVariable UUID userId,
                                                   @Valid @RequestBody UpdateProfileRequest request) {
        return ApiResponse.success(userService.updateProfile(userId, request));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> deleteProfile(@PathVariable UUID userId) {
        userService.deleteProfile(userId);
        return ResponseEntity.noContent().build();
    }
}
