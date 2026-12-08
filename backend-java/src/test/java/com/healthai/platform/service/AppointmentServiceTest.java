package com.healthai.platform.service;

import com.healthai.platform.audit.AuditService;
import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.entity.Appointment;
import com.healthai.platform.domain.entity.Doctor;
import com.healthai.platform.domain.entity.DoctorAvailability;
import com.healthai.platform.domain.entity.User;
import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.domain.enums.AppointmentType;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.dto.AppointmentDto;
import com.healthai.platform.dto.CreateAppointmentRequest;
import com.healthai.platform.dto.RescheduleAppointmentRequest;
import com.healthai.platform.dto.SlotDto;
import com.healthai.platform.exception.BadRequestException;
import com.healthai.platform.exception.ConflictException;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.AppointmentMapper;
import com.healthai.platform.repository.AppointmentRepository;
import com.healthai.platform.repository.DoctorAvailabilityRepository;
import com.healthai.platform.repository.DoctorRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.impl.AppointmentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for slot generation, booking validation and conflict detection in AppointmentServiceImpl.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AppointmentServiceTest {

    /** Monday 2025-03-10 10:05 UTC. */
    private static final Instant NOW = Instant.parse("2025-03-10T10:05:00Z");
    private static final LocalDate MONDAY = LocalDate.of(2025, 3, 10);
    private static final LocalDate NEXT_MONDAY = LocalDate.of(2025, 3, 17);

    @Mock private AppointmentRepository appointmentRepository;
    @Mock private DoctorRepository doctorRepository;
    @Mock private DoctorAvailabilityRepository availabilityRepository;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;

    private AppointmentServiceImpl service;
    private Doctor doctor;
    private UserPrincipal patient;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties(null, null, null, null, "UTC");
        service = new AppointmentServiceImpl(appointmentRepository, doctorRepository, availabilityRepository,
                userRepository, new AppointmentMapper(), auditService, Clock.fixed(NOW, ZoneOffset.UTC), props);

        User doctorUser = new User();
        doctorUser.setId(UUID.randomUUID());
        doctorUser.setFullName("Dr. Sarah Johnson");
        doctorUser.setRole(Role.DOCTOR);
        doctor = new Doctor();
        doctor.setId(UUID.randomUUID());
        doctor.setUser(doctorUser);
        doctor.setSpecialty("Cardiology");

        patient = UserPrincipal.fromClaims(UUID.randomUUID(), "demo@healthai.com", Role.PATIENT);

        when(doctorRepository.existsById(doctor.getId())).thenReturn(true);
        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(availabilityRepository.findByDoctorIdAndDayOfWeekOrderByStartTime(eq(doctor.getId()), eq(1)))
                .thenReturn(List.of(window(LocalTime.of(9, 0), LocalTime.of(17, 0))));
        when(appointmentRepository.findActiveForDoctorBetween(any(), any(), any())).thenReturn(List.of());
        when(appointmentRepository.findActiveForPatientBetween(any(), any(), any())).thenReturn(List.of());
        when(userRepository.getReferenceById(patient.id())).thenReturn(userWithId(patient.id()));
        when(appointmentRepository.saveAndFlush(any(Appointment.class))).thenAnswer(inv -> {
            Appointment a = inv.getArgument(0);
            if (a.getId() == null) {
                a.setId(UUID.randomUUID());
            }
            return a;
        });
    }

    @Test
    void generatesThirtyMinuteSlotsAndMarksBookedAndPastSlotsUnavailable() {
        Appointment booked = appointment(Instant.parse("2025-03-10T14:00:00Z"));
        when(appointmentRepository.findActiveForDoctorBetween(eq(doctor.getId()),
                eq(Instant.parse("2025-03-10T00:00:00Z")), eq(Instant.parse("2025-03-11T00:00:00Z"))))
                .thenReturn(List.of(booked));

        List<SlotDto> slots = service.getSlots(doctor.getId(), MONDAY);

        assertThat(slots).hasSize(16);
        assertThat(slots.get(0).startTime()).isEqualTo(Instant.parse("2025-03-10T09:00:00Z"));
        assertThat(slots.get(15).endTime()).isEqualTo(Instant.parse("2025-03-10T17:00:00Z"));
        assertThat(slots).filteredOn(s -> !s.available()).extracting(SlotDto::startTime).containsExactly(
                Instant.parse("2025-03-10T09:00:00Z"),
                Instant.parse("2025-03-10T09:30:00Z"),
                Instant.parse("2025-03-10T10:00:00Z"),
                Instant.parse("2025-03-10T14:00:00Z"));
    }

    @Test
    void noSlotsOnDaysWithoutAvailability() {
        when(availabilityRepository.findByDoctorIdAndDayOfWeekOrderByStartTime(doctor.getId(), 6)).thenReturn(List.of());

        assertThat(service.getSlots(doctor.getId(), LocalDate.of(2025, 3, 15))).isEmpty();
    }

    @Test
    void slotsForUnknownDoctorReturn404() {
        UUID unknown = UUID.randomUUID();
        when(doctorRepository.existsById(unknown)).thenReturn(false);

        assertThatThrownBy(() -> service.getSlots(unknown, MONDAY)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void booksFreeSlotWithThirtyMinuteDuration() {
        Instant start = Instant.parse("2025-03-17T11:30:00Z");

        AppointmentDto dto = service.book(patient, new CreateAppointmentRequest(doctor.getId(), start, "Checkup", AppointmentType.VIDEO));

        assertThat(dto.startTime()).isEqualTo(start);
        assertThat(dto.endTime()).isEqualTo(Instant.parse("2025-03-17T12:00:00Z"));
        assertThat(dto.status()).isEqualTo(AppointmentStatus.SCHEDULED);
        assertThat(dto.doctorName()).isEqualTo("Dr. Sarah Johnson");
        assertThat(dto.type()).isEqualTo(AppointmentType.VIDEO);
    }

    @Test
    void bookingAlreadyTakenSlotIsAConflict() {
        Instant start = NEXT_MONDAY.atTime(10, 0).toInstant(ZoneOffset.UTC);
        when(appointmentRepository.findActiveForDoctorBetween(doctor.getId(), start, start.plusSeconds(1800)))
                .thenReturn(List.of(appointment(start)));

        assertThatThrownBy(() -> service.book(patient, new CreateAppointmentRequest(doctor.getId(), start, null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already booked");
        verify(appointmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void patientCannotHoldTwoOverlappingAppointments() {
        Instant start = NEXT_MONDAY.atTime(10, 0).toInstant(ZoneOffset.UTC);
        when(appointmentRepository.findActiveForPatientBetween(patient.id(), start, start.plusSeconds(1800)))
                .thenReturn(List.of(appointment(start)));

        assertThatThrownBy(() -> service.book(patient, new CreateAppointmentRequest(doctor.getId(), start, null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("another appointment");
    }

    @Test
    void rejectsMisalignedPastAndOutOfHoursTimes() {
        Instant misaligned = NEXT_MONDAY.atTime(10, 15).toInstant(ZoneOffset.UTC);
        Instant past = Instant.parse("2025-03-10T09:30:00Z");
        Instant evening = NEXT_MONDAY.atTime(17, 0).toInstant(ZoneOffset.UTC);

        assertThatThrownBy(() -> service.book(patient, new CreateAppointmentRequest(doctor.getId(), misaligned, null, null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("30-minute");
        assertThatThrownBy(() -> service.book(patient, new CreateAppointmentRequest(doctor.getId(), past, null, null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> service.book(patient, new CreateAppointmentRequest(doctor.getId(), evening, null, null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("availability");
    }

    @Test
    void rescheduleIgnoresTheAppointmentItselfWhenCheckingConflicts() {
        Instant original = NEXT_MONDAY.atTime(10, 0).toInstant(ZoneOffset.UTC);
        Instant moved = NEXT_MONDAY.atTime(10, 30).toInstant(ZoneOffset.UTC);
        Appointment existing = appointment(original);
        existing.setPatient(userWithId(patient.id()));
        when(appointmentRepository.findByIdWithDoctor(existing.getId())).thenReturn(Optional.of(existing));
        when(appointmentRepository.findActiveForPatientBetween(patient.id(), moved, moved.plusSeconds(1800)))
                .thenReturn(List.of(existing));

        AppointmentDto dto = service.reschedule(patient, existing.getId(), new RescheduleAppointmentRequest(moved));

        assertThat(dto.startTime()).isEqualTo(moved);
        assertThat(dto.endTime()).isEqualTo(moved.plusSeconds(1800));
    }

    @Test
    void cannotCancelSomeoneElsesAppointment() {
        Appointment foreign = appointment(NEXT_MONDAY.atTime(10, 0).toInstant(ZoneOffset.UTC));
        foreign.setPatient(userWithId(UUID.randomUUID()));
        when(appointmentRepository.findByIdWithDoctor(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.cancel(patient, foreign.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(foreign.getStatus()).isEqualTo(AppointmentStatus.SCHEDULED);
    }

    @Test
    void cancelOnlyAllowedForScheduledAppointments() {
        Appointment completed = appointment(Instant.parse("2025-03-01T10:00:00Z"));
        completed.setPatient(userWithId(patient.id()));
        completed.setStatus(AppointmentStatus.COMPLETED);
        when(appointmentRepository.findByIdWithDoctor(completed.getId())).thenReturn(Optional.of(completed));

        assertThatThrownBy(() -> service.cancel(patient, completed.getId())).isInstanceOf(ConflictException.class);
    }

    private Appointment appointment(Instant start) {
        Appointment a = new Appointment();
        a.setId(UUID.randomUUID());
        a.setDoctor(doctor);
        a.setPatient(userWithId(UUID.randomUUID()));
        a.setStartTime(start);
        a.setEndTime(start.plusSeconds(1800));
        a.setStatus(AppointmentStatus.SCHEDULED);
        a.setType(AppointmentType.IN_PERSON);
        return a;
    }

    private DoctorAvailability window(LocalTime start, LocalTime end) {
        DoctorAvailability w = new DoctorAvailability();
        w.setDoctor(doctor);
        w.setDayOfWeek(1);
        w.setStartTime(start);
        w.setEndTime(end);
        return w;
    }

    private static User userWithId(UUID id) {
        User u = new User();
        u.setId(id);
        u.setRole(Role.PATIENT);
        return u;
    }
}
