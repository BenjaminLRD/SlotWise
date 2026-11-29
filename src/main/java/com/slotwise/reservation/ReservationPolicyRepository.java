package com.slotwise.reservation;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationPolicyRepository extends JpaRepository<ReservationPolicy, UUID> {
}
