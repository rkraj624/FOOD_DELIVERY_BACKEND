package users.microservice.services;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import users.microservice.dto.AddressRequest;
import users.microservice.dto.AddressResponse;
import users.microservice.exceptions.ResourceNotFoundException;
import users.microservice.model.Address;
import users.microservice.model.User;
import users.microservice.repository.AddressRepository;
import users.microservice.repository.UserRepository;

import java.util.Locale;
import java.util.UUID;

@Service
public class AddressService {
    private final AddressRepository addressRepository;
    private final UserRepository userRepository;

    public AddressService(AddressRepository addressRepository, UserRepository userRepository) {
        this.addressRepository = addressRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public Page<AddressResponse> list(UUID userId, Pageable pageable) {
        ensureUserExists(userId);
        return addressRepository.findAllByUserId(userId, pageable).map(AddressService::toResponse);
    }

    @Transactional
    public AddressResponse create(UUID userId, AddressRequest request) {
        User user = lockUser(userId);
        Address address = new Address();
        address.setUser(user);
        apply(address, request);
        if (request.defaultAddress()) {
            addressRepository.clearDefaultForUser(userId);
            address.setDefaultAddress(true);
        }
        return toResponse(addressRepository.save(address));
    }

    @Transactional(readOnly = true)
    public AddressResponse get(UUID userId, UUID addressId) {
        return toResponse(requireAddress(userId, addressId));
    }

    @Transactional
    public AddressResponse update(UUID userId, UUID addressId, AddressRequest request) {
        User user = lockUser(userId);
        Address address = requireAddress(userId, addressId);
        apply(address, request);
        if (request.defaultAddress()) {
            addressRepository.clearDefaultForUser(userId);
            address.setDefaultAddress(true);
        } else {
            address.setDefaultAddress(false);
        }
        address.setUser(user);
        return toResponse(addressRepository.save(address));
    }

    @Transactional
    public AddressResponse markDefault(UUID userId, UUID addressId) {
        lockUser(userId);
        Address address = requireAddress(userId, addressId);
        addressRepository.clearDefaultForUser(userId);
        address.setDefaultAddress(true);
        return toResponse(addressRepository.save(address));
    }

    @Transactional
    public void delete(UUID userId, UUID addressId) {
        lockUser(userId);
        addressRepository.delete(requireAddress(userId, addressId));
    }

    private User lockUser(UUID userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User profile not found"));
    }

    private void ensureUserExists(UUID userId) {
        if (!userRepository.existsById(userId)) {
            throw new ResourceNotFoundException("User profile not found");
        }
    }

    private Address requireAddress(UUID userId, UUID addressId) {
        return addressRepository.findByIdAndUserId(addressId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Delivery address not found"));
    }

    private static void apply(Address address, AddressRequest request) {
        address.setLabelName(request.labelName().trim());
        address.setLabel(request.label());
        address.setStreet(request.street().trim());
        address.setCity(request.city().trim());
        address.setState(request.state().trim());
        address.setPostalCode(request.postalCode().trim());
        address.setCountry(request.country().trim().toUpperCase(Locale.ROOT));
    }

    private static AddressResponse toResponse(Address address) {
        return new AddressResponse(address.getId(), address.getLabelName(), address.getLabel(),
                address.getStreet(), address.getCity(), address.getState(), address.getPostalCode(),
                address.getCountry(), address.isDefaultAddress());
    }
}


