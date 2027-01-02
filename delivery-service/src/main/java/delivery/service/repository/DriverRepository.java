package delivery.service.repository;

import delivery.service.entity.Driver;
import delivery.service.enums.DriverStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DriverRepository extends JpaRepository<Driver, UUID> {
    Optional<Driver> findByUserId(UUID userId);

    List<Driver> findByIdInAndStatus(Collection<UUID> ids, DriverStatus status);

    List<Driver> findByStatus(DriverStatus status);
}
