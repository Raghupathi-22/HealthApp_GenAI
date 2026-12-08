package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.Appointment;
import org.springframework.data.jpa.repository.JpaRepository;
import com.healthai.platform.domain.enums.AppointmentStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Queries for appointments, including overlap detection used for conflict checks.
 */
public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    @Query("select a from Appointment a join fetch a.doctor d join fetch d.user where a.patient.id = :patientId "
            + "and (:status is null or a.status = :status) order by a.startTime desc")
    List<Appointment> findForPatient(@Param("patientId") UUID patientId, @Param("status") AppointmentStatus status);

    @Query("select a from Appointment a join fetch a.doctor d join fetch d.user where d.id = :doctorId "
            + "and (:status is null or a.status = :status) order by a.startTime desc")
    List<Appointment> findForDoctor(@Param("doctorId") UUID doctorId, @Param("status") AppointmentStatus status);

    @Query("select a from Appointment a join fetch a.doctor d join fetch d.user where a.id = :id")
    Optional<Appointment> findByIdWithDoctor(@Param("id") UUID id);

    /** Active appointments of a doctor overlapping the half-open interval [from, to). */
    @Query("select a from Appointment a where a.doctor.id = :doctorId and a.status = com.healthai.platform.domain.enums.AppointmentStatus.SCHEDULED "
            + "and a.startTime < :to and a.endTime > :from")
    List<Appointment> findActiveForDoctorBetween(@Param("doctorId") UUID doctorId, @Param("from") Instant from, @Param("to") Instant to);

    /** Active appointments of a patient overlapping the half-open interval [from, to). */
    @Query("select a from Appointment a where a.patient.id = :patientId and a.status = com.healthai.platform.domain.enums.AppointmentStatus.SCHEDULED "
            + "and a.startTime < :to and a.endTime > :from")
    List<Appointment> findActiveForPatientBetween(@Param("patientId") UUID patientId, @Param("from") Instant from, @Param("to") Instant to);

    long countByPatientIdAndStatusAndStartTimeAfter(UUID patientId, AppointmentStatus status, Instant after);

    @Query("select a from Appointment a join fetch a.doctor d join fetch d.user where a.patient.id = :patientId "
            + "and a.status = com.healthai.platform.domain.enums.AppointmentStatus.SCHEDULED and a.startTime > :now order by a.startTime asc")
    List<Appointment> findUpcomingForPatient(@Param("patientId") UUID patientId, @Param("now") Instant now);

    List<Appointment> findByPatientIdAndStartTimeGreaterThanEqual(UUID patientId, Instant from);
}
