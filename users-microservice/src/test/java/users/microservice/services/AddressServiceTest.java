package users.microservice.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import users.microservice.dto.AddressRequest;
import users.microservice.exceptions.ResourceNotFoundException;
import users.microservice.model.Address;
import users.microservice.model.AddressLabel;
import users.microservice.model.User;
import users.microservice.repository.AddressRepository;
import users.microservice.repository.UserRepository;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AddressServiceTest {
    @Mock
    private AddressRepository addressRepository;
    @Mock
    private UserRepository userRepository;
    @InjectMocks
    private AddressService addressService;

    @Test
    void addressCannotBeReadByAnotherUser() {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID addressId = UUID.randomUUID();
        when(addressRepository.findByIdAndUserId(addressId, otherUserId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> addressService.get(otherUserId, addressId));
    }

    @Test
    void markingDefaultClearsExistingDefaultBeforeSavingAddress() {
        UUID userId = UUID.randomUUID();
        UUID addressId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        Address address = new Address();
        address.setId(addressId);
        address.setUser(user);
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
        when(addressRepository.findByIdAndUserId(addressId, userId)).thenReturn(Optional.of(address));
        when(addressRepository.save(any(Address.class))).thenAnswer(invocation -> invocation.getArgument(0));

        addressService.markDefault(userId, addressId);

        verify(addressRepository).clearDefaultForUser(userId);
        verify(addressRepository).save(address);
    }

    @Test
    void missingOwnerPreventsAddressCreation() {
        UUID userId = UUID.randomUUID();
        AddressRequest request = new AddressRequest("Home", AddressLabel.HOME, "1 Main St", "City",
                "State", "12345", "US", false);
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> addressService.create(userId, request));
        verify(addressRepository, never()).save(any());
    }
}

