package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.DoctorAvailability;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

/**
 * Persistence operations for doctor weekly availability windows.
 */
public interface DoctorAvailabilityRepository extends JpaRepository<DoctorAvailability, UUID> {

    List<DoctorAvailability> findByDoctorIdAndDayOfWeekOrderByStartTime(UUID doctorId, Integer dayOfWeek);
}
