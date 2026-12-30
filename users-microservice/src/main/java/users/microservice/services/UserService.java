package users.microservice.services;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import users.microservice.dto.RegisterRequest;
import users.microservice.dto.UpdateProfileRequest;
import users.microservice.dto.UserResponse;
import users.microservice.exceptions.ConflictException;
import users.microservice.exceptions.ResourceNotFoundException;
import users.microservice.model.User;
import users.microservice.repository.AddressRepository;
import users.microservice.repository.UserRepository;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
public class UserService {
    private final UserRepository userRepository;
    private final AddressRepository addressRepository;

    public UserService(UserRepository userRepository, AddressRepository addressRepository) {
        this.userRepository = userRepository;
        this.addressRepository = addressRepository;
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String phoneNumber = request.phoneNumber().trim();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("Email is already registered");
        }
        if (userRepository.existsByPhoneNumber(phoneNumber)) {
            throw new ConflictException("Phone number is already registered");
        }

        Instant now = Instant.now();
        User user = new User();
        user.setName(request.name().trim());
        user.setEmail(email);
        user.setPhoneNumber(phoneNumber);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return toResponse(userRepository.save(user));
    }

    @Transactional(readOnly = true)
    public UserResponse getProfile(UUID userId) {
        return toResponse(requireUser(userId));
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = requireUser(userId);
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String phoneNumber = request.phoneNumber().trim();
        if (userRepository.existsByEmailIgnoreCaseAndIdNot(email, userId)) {
            throw new ConflictException("Email is already registered");
        }
        if (userRepository.existsByPhoneNumberAndIdNot(phoneNumber, userId)) {
            throw new ConflictException("Phone number is already registered");
        }
        user.setName(request.name().trim());
        user.setEmail(email);
        user.setPhoneNumber(phoneNumber);
        user.setUpdatedAt(Instant.now());
        return toResponse(userRepository.save(user));
    }

    @Transactional
    public void deleteProfile(UUID userId) {
        User user = requireUser(userId);
        addressRepository.deleteAllByUserId(userId);
        userRepository.delete(user);
    }

    private User requireUser(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User profile not found"));
    }

    private static UserResponse toResponse(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail(), user.getPhoneNumber(),
                user.getCreatedAt(), user.getUpdatedAt());
    }
}
