package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.Doctor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read access to doctors (with their user row fetched for names).
 */
public interface DoctorRepository extends JpaRepository<Doctor, UUID> {

    @Query("select d from Doctor d join fetch d.user u order by u.fullName")
    List<Doctor> findAllWithUser();

    @Query("select d from Doctor d join fetch d.user u where lower(d.specialty) = lower(:specialty) order by u.fullName")
    List<Doctor> findBySpecialtyWithUser(@Param("specialty") String specialty);

    Optional<Doctor> findByUserId(UUID userId);
}
