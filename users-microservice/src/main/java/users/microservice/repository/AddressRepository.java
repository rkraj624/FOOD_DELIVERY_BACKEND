package users.microservice.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import users.microservice.model.Address;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface AddressRepository extends JpaRepository<Address, UUID> {
    Page<Address> findAllByUserId(UUID userId, Pageable pageable);

    Optional<Address> findByIdAndUserId(UUID id, UUID userId);

    @Modifying
    @Query("update Address address set address.defaultAddress = false where address.user.id = :userId and address.defaultAddress = true")
    void clearDefaultForUser(@Param("userId") UUID userId);

    void deleteAllByUserId(UUID userId);
}

