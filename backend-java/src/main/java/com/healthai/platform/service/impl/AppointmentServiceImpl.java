package com.healthai.platform.service.impl;

import com.healthai.platform.audit.AuditAction;
import com.healthai.platform.audit.AuditService;
import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.entity.Appointment;
import com.healthai.platform.domain.entity.Doctor;
import com.healthai.platform.domain.entity.DoctorAvailability;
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
import com.healthai.platform.service.AppointmentService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Default {@link AppointmentService}. Slots are 30 minutes long and generated from the doctor's weekly
 * availability in the clinic time zone ({@code app.clinic-timezone}); a slot is unavailable when it is in
 * the past or overlaps a SCHEDULED appointment. Bookings are validated against availability, slot alignment,
 * doctor double-booking and patient double-booking (plus a DB partial unique index as a race guard).
 */
@Service
public class AppointmentServiceImpl implements AppointmentService {

    static final Duration SLOT_LENGTH = Duration.ofMinutes(30);

    private final AppointmentRepository appointmentRepository;
    private final DoctorRepository doctorRepository;
    private final DoctorAvailabilityRepository availabilityRepository;
    private final UserRepository userRepository;
    private final AppointmentMapper appointmentMapper;
    private final AuditService auditService;
    private final Clock clock;
    private final ZoneId zone;

    public AppointmentServiceImpl(AppointmentRepository appointmentRepository,
                                  DoctorRepository doctorRepository,
                                  DoctorAvailabilityRepository availabilityRepository,
                                  UserRepository userRepository,
                                  AppointmentMapper appointmentMapper,
                                  AuditService auditService,
                                  Clock clock,
                                  AppProperties properties) {
        this.appointmentRepository = appointmentRepository;
        this.doctorRepository = doctorRepository;
        this.availabilityRepository = availabilityRepository;
        this.userRepository = userRepository;
        this.appointmentMapper = appointmentMapper;
        this.auditService = auditService;
        this.clock = clock;
        this.zone = ZoneId.of(properties.clinicTimezone());
    }

    @Override
    @Transactional(readOnly = true)
    public List<SlotDto> getSlots(UUID doctorId, LocalDate date) {
        if (!doctorRepository.existsById(doctorId)) {
            throw ResourceNotFoundException.of("Doctor", doctorId);
        }
        List<DoctorAvailability> windows =
                availabilityRepository.findByDoctorIdAndDayOfWeekOrderByStartTime(doctorId, date.getDayOfWeek().getValue());
        if (windows.isEmpty()) {
            return List.of();
        }
        Instant dayStart = date.atStartOfDay(zone).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();
        List<Appointment> booked = appointmentRepository.findActiveForDoctorBetween(doctorId, dayStart, dayEnd);
        Instant now = clock.instant();

        List<SlotDto> slots = new ArrayList<>();
        for (DoctorAvailability window : windows) {
            int endMinute = window.getEndTime().toSecondOfDay() / 60;
            int slotMinutes = (int) SLOT_LENGTH.toMinutes();
            for (int m = window.getStartTime().toSecondOfDay() / 60; m + slotMinutes <= endMinute; m += slotMinutes) {
                Instant start = ZonedDateTime.of(date, LocalTime.ofSecondOfDay(m * 60L), zone).toInstant();
                Instant end = start.plus(SLOT_LENGTH);
                boolean available = start.isAfter(now) && booked.stream().noneMatch(a -> overlaps(a, start, end));
                slots.add(new SlotDto(start, end, available));
            }
        }
        slots.sort(Comparator.comparing(SlotDto::startTime));
        return slots;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppointmentDto> list(UserPrincipal principal, AppointmentStatus status) {
        List<Appointment> result;
        if (principal.role() == Role.DOCTOR) {
            result = doctorRepository.findByUserId(principal.id())
                    .map(d -> appointmentRepository.findForDoctor(d.getId(), status))
                    .orElseGet(List::of);
        } else {
            result = appointmentRepository.findForPatient(principal.id(), status);
        }
        return result.stream().map(appointmentMapper::toDto).toList();
    }

    @Override
    @Transactional
    public AppointmentDto book(UserPrincipal principal, CreateAppointmentRequest request) {
        Doctor doctor = doctorRepository.findById(request.doctorId())
                .orElseThrow(() -> ResourceNotFoundException.of("Doctor", request.doctorId()));
        if (doctor.getUser().getId().equals(principal.id())) {
            throw new BadRequestException("Doctors cannot book appointments with themselves");
        }
        Instant start = request.startTime();
        Instant end = start.plus(SLOT_LENGTH);
        validateSlot(doctor, start);
        ensureNoConflicts(doctor.getId(), principal.id(), start, end, null);

        Appointment appointment = new Appointment();
        appointment.setPatient(userRepository.getReferenceById(principal.id()));
        appointment.setDoctor(doctor);
        appointment.setStartTime(start);
        appointment.setEndTime(end);
        appointment.setStatus(AppointmentStatus.SCHEDULED);
        appointment.setType(request.type() != null ? request.type() : AppointmentType.IN_PERSON);
        appointment.setReason(request.reason());
        appointment = saveAndFlush(appointment);

        auditService.log(principal.id(), AuditAction.APPOINTMENT_BOOKED, "appointment", appointment.getId(),
                Map.of("doctorId", doctor.getId().toString(), "startTime", start.toString()));
        return appointmentMapper.toDto(appointment);
    }

    @Override
    @Transactional
    public AppointmentDto cancel(UserPrincipal principal, UUID appointmentId) {
        Appointment appointment = findAccessible(principal, appointmentId);
        if (appointment.getStatus() != AppointmentStatus.SCHEDULED) {
            throw new ConflictException("Only scheduled appointments can be cancelled");
        }
        appointment.setStatus(AppointmentStatus.CANCELLED);
        appointment = saveAndFlush(appointment);
        auditService.log(principal.id(), AuditAction.APPOINTMENT_CANCELLED, "appointment", appointmentId);
        return appointmentMapper.toDto(appointment);
    }

    @Override
    @Transactional
    public AppointmentDto reschedule(UserPrincipal principal, UUID appointmentId, RescheduleAppointmentRequest request) {
        Appointment appointment = findAccessible(principal, appointmentId);
        if (appointment.getStatus() != AppointmentStatus.SCHEDULED) {
            throw new ConflictException("Only scheduled appointments can be rescheduled");
        }
        Instant start = request.startTime();
        Instant end = start.plus(SLOT_LENGTH);
        validateSlot(appointment.getDoctor(), start);
        ensureNoConflicts(appointment.getDoctor().getId(), appointment.getPatient().getId(), start, end, appointmentId);

        Instant previous = appointment.getStartTime();
        appointment.setStartTime(start);
        appointment.setEndTime(end);
        appointment = saveAndFlush(appointment);
        auditService.log(principal.id(), AuditAction.APPOINTMENT_RESCHEDULED, "appointment", appointmentId,
                Map.of("from", previous.toString(), "to", start.toString()));
        return appointmentMapper.toDto(appointment);
    }

    /** Validates that {@code start} is in the future, aligned to the 30-minute grid and inside an availability window. */
    void validateSlot(Doctor doctor, Instant start) {
        if (!start.isAfter(clock.instant())) {
            throw new BadRequestException("Appointment time must be in the future");
        }
        ZonedDateTime local = start.atZone(zone);
        if (local.getMinute() % 30 != 0 || local.getSecond() != 0 || local.getNano() != 0) {
            throw new BadRequestException("Appointment time must align to a 30-minute slot (e.g. 10:00 or 10:30)");
        }
        LocalTime startTime = local.toLocalTime();
        LocalTime endTime = startTime.plus(SLOT_LENGTH);
        boolean withinAvailability = availabilityRepository
                .findByDoctorIdAndDayOfWeekOrderByStartTime(doctor.getId(), local.getDayOfWeek().getValue())
                .stream()
                .anyMatch(w -> !startTime.isBefore(w.getStartTime())
                        && !endTime.isAfter(w.getEndTime())
                        && endTime.isAfter(startTime));
        if (!withinAvailability) {
            throw new BadRequestException("Selected time is outside the doctor's availability");
        }
    }

    private void ensureNoConflicts(UUID doctorId, UUID patientId, Instant start, Instant end, UUID excludeId) {
        boolean doctorBusy = appointmentRepository.findActiveForDoctorBetween(doctorId, start, end).stream()
                .anyMatch(a -> !a.getId().equals(excludeId));
        if (doctorBusy) {
            throw new ConflictException("This time slot is already booked");
        }
        boolean patientBusy = appointmentRepository.findActiveForPatientBetween(patientId, start, end).stream()
                .anyMatch(a -> !a.getId().equals(excludeId));
        if (patientBusy) {
            throw new ConflictException("You already have another appointment at this time");
        }
    }

    private Appointment findAccessible(UserPrincipal principal, UUID appointmentId) {
        Appointment appointment = appointmentRepository.findByIdWithDoctor(appointmentId)
                .orElseThrow(() -> ResourceNotFoundException.of("Appointment", appointmentId));
        boolean isPatient = appointment.getPatient().getId().equals(principal.id());
        boolean isDoctor = appointment.getDoctor().getUser().getId().equals(principal.id());
        if (!isPatient && !isDoctor && !principal.isAdmin()) {
            throw ResourceNotFoundException.of("Appointment", appointmentId);
        }
        return appointment;
    }

    private Appointment saveAndFlush(Appointment appointment) {
        try {
            return appointmentRepository.saveAndFlush(appointment);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("This time slot is already booked", ex);
        }
    }

    private static boolean overlaps(Appointment a, Instant start, Instant end) {
        return a.getStartTime().isBefore(end) && a.getEndTime().isAfter(start);
    }
}
