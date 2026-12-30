package users.microservice.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import users.microservice.dto.RegisterRequest;
import users.microservice.exceptions.ConflictException;
import users.microservice.model.User;
import users.microservice.repository.AddressRepository;
import users.microservice.repository.UserRepository;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock
    private UserRepository userRepository;
    @Mock
    private AddressRepository addressRepository;
    @InjectMocks
    private UserService userService;

    @Test
    void registrationCreatesProfileWithoutCredentialData() {
        when(userRepository.existsByEmailIgnoreCase("person@example.com")).thenReturn(false);
        when(userRepository.existsByPhoneNumber("+14155550123")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(UUID.randomUUID());
            return user;
        });

        var result = userService.register(new RegisterRequest("Person", "Person@Example.com", "+14155550123"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("Person", captor.getValue().getName());
        assertEquals("person@example.com", captor.getValue().getEmail());
        assertEquals("+14155550123", captor.getValue().getPhoneNumber());
        assertEquals(captor.getValue().getId(), result.id());
    }

    @Test
    void registrationRejectsDuplicateEmail() {
        when(userRepository.existsByEmailIgnoreCase("person@example.com")).thenReturn(true);

        assertThrows(ConflictException.class, () -> userService.register(
                new RegisterRequest("Person", "person@example.com", "+14155550123")));

        verify(userRepository, never()).save(any());
    }
}

