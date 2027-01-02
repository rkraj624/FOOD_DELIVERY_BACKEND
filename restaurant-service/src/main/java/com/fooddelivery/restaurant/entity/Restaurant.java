package com.fooddelivery.restaurant.entity;

import com.fooddelivery.restaurant.enums.RestaurantStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(name = "restaurants")
@Getter
@Setter
@NoArgsConstructor
public class Restaurant {

	@Id
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(nullable = false, updatable = false, columnDefinition = "CHAR(36)")
	private UUID id;

	@Column(nullable = false, length = 150)
	private String name;

	@Column(length = 1000)
	private String description;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(nullable = false, columnDefinition = "CHAR(36)")
	private UUID ownerId;

	@Column(nullable = false, unique = true, length = 254)
	private String email;

	@Column(nullable = false, length = 30)
	private String phone;

	@Column(nullable = false, length = 255)
	private String address;

	@Column(nullable = false, length = 100)
	private String city;

	@Column(nullable = false, length = 100)
	private String state;

	@Column(nullable = false, length = 20)
	private String postalCode;

	@Column(precision = 10, scale = 7)
	private BigDecimal latitude;

	@Column(precision = 10, scale = 7)
	private BigDecimal longitude;

	@Column(length = 500)
	private String cuisines;

	@Column(precision = 2, scale = 1)
	private BigDecimal rating = BigDecimal.ZERO;

	@Column(name = "avg_delivery_time_minutes")
	private Integer avgDeliveryTimeMinutes = 30;

	@Column(name = "price_range", length = 20)
	private String priceRange;

	@Column(name = "image_url", length = 500)
	private String imageUrl;

	@Column(nullable = false)
	private LocalTime openingTime;

	@Column(nullable = false)
	private LocalTime closingTime;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private RestaurantStatus restaurantStatus;

	@Column(nullable = false, updatable = false)
	private Instant createdAt;

	@Column(nullable = false)
	private Instant updatedAt;

	private Instant deletedAt;

	@PrePersist
	void onCreate() {
		Instant now = Instant.now();
		if (id == null) {
			id = UUID.randomUUID();
		}
		createdAt = now;
		updatedAt = now;
	}

	@PreUpdate
	void onUpdate() {
		updatedAt = Instant.now();
	}

	public boolean isDeleted() {
		return deletedAt != null;
	}
}
