package auth.service.services;

import auth.service.dto.*;
import auth.service.entity.Role;
import auth.service.entity.User;
import auth.service.entity.UserRole;
import auth.service.enums.RoleName;
import auth.service.enums.UserStatus;
import auth.service.exceptions.AccountInactiveException;
import auth.service.exceptions.InvalidCredentialsException;
import auth.service.exceptions.InvalidTokenException;
import auth.service.exceptions.ResourceNotFoundException;
import auth.service.exceptions.UserAlreadyExistsException;
import auth.service.repository.RoleRepository;
import auth.service.repository.UserRepository;
import auth.service.repository.UserRoleRepository;
import jakarta.validation.Valid;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuthService {
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final RefreshTokenService refreshTokenService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            UserRoleRepository userRoleRepository,
            RefreshTokenService refreshTokenService,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.userRoleRepository = userRoleRepository;
        this.refreshTokenService = refreshTokenService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public UserResponse register(@Valid RegisterRequest request) {
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        if (userRepository.existsByEmail(email)) {
            throw new UserAlreadyExistsException("User already exists with email: " + email);
        }

        Role customerRole = roleRepository.findByName(RoleName.CUSTOMER.name())
                .orElseThrow(() -> new IllegalStateException("Default role not found: " + RoleName.CUSTOMER.name()));

        User user = User.builder()
                .username(request.getName().trim())
                .email(email)
                .password(passwordEncoder.encode(request.getPassword()))
                .status(UserStatus.ACTIVE)
                .build();

        User savedUser = userRepository.save(user);

        UserRole userRole = UserRole.builder()
                .id(new UserRole.UserRoleId(savedUser.getId(), customerRole.getId()))
                .user(savedUser)
                .role(customerRole)
                .build();

        userRoleRepository.save(userRole);

        return UserResponse.builder()
                .id(savedUser.getId())
                .name(savedUser.getUsername())
                .email(savedUser.getEmail())
                .roles(Set.of(customerRole.getName()))
                .build();
    }

    @Transactional
    public AuthResponse login(@Valid LoginRequest request) {
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AccountInactiveException(
                    "User account is " + user.getStatus().name().toLowerCase(Locale.ROOT)
            );
        }

        return issueAuthResponse(user);
    }

    @Transactional(noRollbackFor = InvalidTokenException.class)
    public AuthResponse refresh(@Valid RefreshTokenRequest request) {
        RefreshTokenService.RotatedToken rotated = refreshTokenService.rotateRefreshToken(request.getRefreshToken());
        return issueAuthResponse(rotated.user(), rotated.newRawToken());
    }

    @Transactional
    public void logout(@Valid RefreshTokenRequest request) {
        refreshTokenService.revokeByRawToken(request.getRefreshToken());
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new InvalidTokenException("Invalid authentication token");
        }

        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException ex) {
            throw new InvalidTokenException("Invalid authentication token");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Set<String> roles = getUserRoleNames(user.getId());

        return UserResponse.builder()
                .id(user.getId())
                .name(user.getUsername())
                .email(user.getEmail())
                .roles(roles)
                .build();
    }

    private AuthResponse issueAuthResponse(User user) {
        String rawRefreshToken = refreshTokenService.createRefreshToken(user);
        return issueAuthResponse(user, rawRefreshToken);
    }

    private AuthResponse issueAuthResponse(User user, String rawRefreshToken) {
        Set<String> roles = getUserRoleNames(user.getId());

        String accessToken = jwtService.generateToken(user.getId(), user.getEmail(), roles);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(rawRefreshToken)
                .tokenType("Bearer")
                .expiresIn(jwtService.getAccessTokenExpirySeconds())
                .roles(roles)
                .build();
    }

    private Set<String> getUserRoleNames(UUID userId) {
        return userRoleRepository.findByUserIdWithRole(userId).stream()
                .map(userRole -> userRole.getRole().getName())
                .collect(Collectors.toSet());
    }
}
