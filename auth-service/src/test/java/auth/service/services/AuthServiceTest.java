package auth.service.services;

import auth.service.dto.AuthResponse;
import auth.service.dto.LoginRequest;
import auth.service.dto.RefreshTokenRequest;
import auth.service.dto.RegisterRequest;
import auth.service.dto.UserResponse;
import auth.service.entity.Role;
import auth.service.entity.User;
import auth.service.entity.UserRole;
import auth.service.enums.RoleName;
import auth.service.enums.UserStatus;
import auth.service.exceptions.AccountInactiveException;
import auth.service.exceptions.InvalidCredentialsException;
import auth.service.exceptions.InvalidTokenException;
import auth.service.exceptions.ResourceNotFoundException;
import auth.service.exceptions.TooManyRequestsException;
import auth.service.exceptions.UserAlreadyExistsException;
import auth.service.repository.RoleRepository;
import auth.service.repository.UserRepository;
import auth.service.repository.UserRoleRepository;
import auth.service.security.AccessTokenRevocationService;
import auth.service.security.LoginAttemptService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private UserRoleRepository userRoleRepository;
    @Mock
    private RefreshTokenService refreshTokenService;
    @Mock
    private AccessTokenRevocationService accessTokenRevocationService;
    @Mock
    private LoginAttemptService loginAttemptService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;

    @InjectMocks
    private AuthService authService;

    private User activeUser;
    private Role customerRole;
    private UserRole userRole;

    @BeforeEach
    void setUp() {
        UUID userId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();

        activeUser = User.builder()
                .id(userId)
                .username("Alice")
                .email("alice@example.com")
                .password("encoded-password")
                .status(UserStatus.ACTIVE)
                .build();

        customerRole = Role.builder()
                .id(roleId)
                .name(RoleName.CUSTOMER.name())
                .build();

        userRole = UserRole.builder()
                .id(new UserRole.UserRoleId(userId, roleId))
                .user(activeUser)
                .role(customerRole)
                .build();
    }

    @Test
    void register_createsUserAndAssignsCustomerRole() {
        RegisterRequest request = RegisterRequest.builder()
                .name("  Alice  ")
                .email("  Alice@Example.com ")
                .password("secret123")
                .build();

        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(roleRepository.findByName("CUSTOMER")).thenReturn(Optional.of(customerRole));
        when(passwordEncoder.encode("secret123")).thenReturn("encoded-password");
        when(userRepository.save(any(User.class))).thenReturn(activeUser);

        UserResponse response = authService.register(request);

        assertThat(response.getId()).isEqualTo(activeUser.getId());
        assertThat(response.getName()).isEqualTo("Alice");
        assertThat(response.getEmail()).isEqualTo("alice@example.com");
        assertThat(response.getRoles()).containsExactly("CUSTOMER");
        verify(userRoleRepository).save(any(UserRole.class));
    }

    @Test
    void register_throwsWhenEmailAlreadyExists() {
        RegisterRequest request = RegisterRequest.builder()
                .name("Alice")
                .email("alice@example.com")
                .password("secret123")
                .build();

        when(userRepository.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(UserAlreadyExistsException.class);
    }

    @Test
    void login_returnsAuthResponseForValidActiveUser() {
        LoginRequest request = LoginRequest.builder()
                .email("ALICE@EXAMPLE.COM")
                .password("secret123")
                .build();

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("secret123", "encoded-password")).thenReturn(true);
        when(userRoleRepository.findByUserIdWithRole(activeUser.getId())).thenReturn(List.of(userRole));
        when(jwtService.generateToken(eq(activeUser.getId()), eq("alice@example.com"), eq(Set.of("CUSTOMER"))))
                .thenReturn("jwt-access-token");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenService.createRefreshToken(activeUser)).thenReturn("raw-refresh-token");

        AuthResponse response = authService.login(request);

        assertThat(response.getAccessToken()).isEqualTo("jwt-access-token");
        assertThat(response.getRefreshToken()).isEqualTo("raw-refresh-token");
        assertThat(response.getTokenType()).isEqualTo("Bearer");
        assertThat(response.getExpiresIn()).isEqualTo(900L);
        assertThat(response.getRoles()).containsExactly("CUSTOMER");
    }

    @Test
    void register_translatesDataIntegrityViolationToConflict() {
        RegisterRequest request = RegisterRequest.builder()
                .name("Alice")
                .email("alice@example.com")
                .password("secret123")
                .build();

        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(roleRepository.findByName("CUSTOMER")).thenReturn(Optional.of(customerRole));
        when(passwordEncoder.encode("secret123")).thenReturn("encoded-password");
        when(userRepository.save(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(UserAlreadyExistsException.class)
                .hasMessageNotContaining("alice@example.com");
    }

    @Test
    void login_throwsInvalidCredentialsForWrongPasswordOrMissingUser() {
        LoginRequest request = LoginRequest.builder()
                .email("alice@example.com")
                .password("wrong")
                .build();

        when(loginAttemptService.reserveAttempt("alice@example.com")).thenReturn(0L);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(passwordEncoder).matches(eq("wrong"), any(String.class));

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("wrong", "encoded-password")).thenReturn(false);
        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void login_throwsTooManyRequestsWhenAccountLocked() {
        LoginRequest request = LoginRequest.builder()
                .email("alice@example.com")
                .password("secret123")
                .build();

        when(loginAttemptService.reserveAttempt("alice@example.com")).thenReturn(60L);

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void login_throwsAccountInactiveWhenUserBlocked() {
        activeUser.setStatus(UserStatus.BLOCKED);
        LoginRequest request = LoginRequest.builder()
                .email("alice@example.com")
                .password("secret123")
                .build();

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("secret123", "encoded-password")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(AccountInactiveException.class);
    }

    @Test
    void refresh_rotatesTokenAndReturnsNewAuthResponse() {
        RefreshTokenRequest request = RefreshTokenRequest.builder()
                .refreshToken("old-refresh")
                .build();

        when(refreshTokenService.rotateRefreshToken("old-refresh"))
                .thenReturn(new RefreshTokenService.RotatedToken(activeUser, "new-refresh"));
        when(userRoleRepository.findByUserIdWithRole(activeUser.getId())).thenReturn(List.of(userRole));
        when(jwtService.generateToken(eq(activeUser.getId()), eq("alice@example.com"), eq(Set.of("CUSTOMER"))))
                .thenReturn("new-jwt");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);

        AuthResponse response = authService.refresh(request);

        assertThat(response.getAccessToken()).isEqualTo("new-jwt");
        assertThat(response.getRefreshToken()).isEqualTo("new-refresh");
        assertThat(response.getRoles()).containsExactly("CUSTOMER");
    }

    @Test
    void logout_revokesBothAccessTokenJtiAndRefreshToken() {
        Instant expiresAt = Instant.now().plusSeconds(900);
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .jti("jti-123")
                .subject(activeUser.getId().toString())
                .issuedAt(Instant.now())
                .expiresAt(expiresAt)
                .build();
        RefreshTokenRequest request = RefreshTokenRequest.builder()
                .refreshToken("some-refresh")
                .build();

        authService.logout(jwt, request);

        verify(accessTokenRevocationService).revoke("jti-123", expiresAt);
        verify(refreshTokenService).revokeByRawToken("some-refresh", activeUser.getId());
    }

    @Test
    void getCurrentUser_returnsUserResponseForValidJwt() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(activeUser.getId().toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        when(userRepository.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));
        when(userRoleRepository.findByUserIdWithRole(activeUser.getId())).thenReturn(List.of(userRole));

        UserResponse response = authService.getCurrentUser(jwt);

        assertThat(response.getId()).isEqualTo(activeUser.getId());
        assertThat(response.getName()).isEqualTo("Alice");
        assertThat(response.getEmail()).isEqualTo("alice@example.com");
        assertThat(response.getRoles()).containsExactly("CUSTOMER");
    }

    @Test
    void getCurrentUser_rejectsNullInvalidSubjectAndMissingUser() {
        assertThatThrownBy(() -> authService.getCurrentUser(null))
                .isInstanceOf(InvalidTokenException.class);

        Jwt badJwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("not-a-uuid")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        assertThatThrownBy(() -> authService.getCurrentUser(badJwt))
                .isInstanceOf(InvalidTokenException.class);

        UUID unknownId = UUID.randomUUID();
        Jwt validJwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(unknownId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(userRepository.findById(unknownId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.getCurrentUser(validJwt))
                .isInstanceOf(ResourceNotFoundException.class);

        activeUser.setStatus(UserStatus.BLOCKED);
        Jwt blockedJwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(activeUser.getId().toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(userRepository.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));
        assertThatThrownBy(() -> authService.getCurrentUser(blockedJwt))
                .isInstanceOf(AccountInactiveException.class);
    }
}
