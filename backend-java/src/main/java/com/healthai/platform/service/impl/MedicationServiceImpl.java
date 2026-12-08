package com.healthai.platform.service.impl;

import com.healthai.platform.audit.AuditAction;
import com.healthai.platform.audit.AuditService;
import com.healthai.platform.domain.entity.Medication;
import com.healthai.platform.domain.entity.MedicationIntake;
import com.healthai.platform.domain.enums.IntakeStatus;
import com.healthai.platform.dto.AdherenceDto;
import com.healthai.platform.dto.DailyAdherenceDto;
import com.healthai.platform.dto.IntakeDto;
import com.healthai.platform.dto.IntakeRequest;
import com.healthai.platform.dto.MedicationDto;
import com.healthai.platform.dto.MedicationRequest;
import com.healthai.platform.exception.BadRequestException;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.MedicationMapper;
import com.healthai.platform.repository.MedicationIntakeRepository;
import com.healthai.platform.repository.MedicationRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.service.MedicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Default {@link MedicationService}. Adherence = TAKEN / (TAKEN + MISSED + SKIPPED) * 100 over the requested
 * window (UTC days, today inclusive), rounded to one decimal; days without logged doses have a {@code null} rate.
 */
@Service
@RequiredArgsConstructor
public class MedicationServiceImpl implements MedicationService {

    private final MedicationRepository medicationRepository;
    private final MedicationIntakeRepository intakeRepository;
    private final UserRepository userRepository;
    private final MedicationMapper mapper;
    private final AuditService auditService;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public List<MedicationDto> list(UUID userId, Boolean active) {
        List<Medication> meds = active == null
                ? medicationRepository.findByUserIdOrderByCreatedAtDesc(userId)
                : medicationRepository.findByUserIdAndActiveOrderByCreatedAtDesc(userId, active);
        return meds.stream().map(mapper::toDto).toList();
    }

    @Override
    @Transactional
    public MedicationDto create(UUID userId, MedicationRequest request) {
        Medication medication = new Medication();
        medication.setUser(userRepository.getReferenceById(userId));
        apply(medication, request);
        medication = medicationRepository.saveAndFlush(medication);
        auditService.log(userId, AuditAction.MEDICATION_CREATED, "medication", medication.getId());
        return mapper.toDto(medication);
    }

    @Override
    @Transactional
    public MedicationDto update(UUID userId, UUID medicationId, MedicationRequest request) {
        Medication medication = find(userId, medicationId);
        apply(medication, request);
        medication = medicationRepository.saveAndFlush(medication);
        auditService.log(userId, AuditAction.MEDICATION_UPDATED, "medication", medicationId);
        return mapper.toDto(medication);
    }

    @Override
    @Transactional
    public void delete(UUID userId, UUID medicationId) {
        Medication medication = find(userId, medicationId);
        intakeRepository.deleteByMedicationId(medicationId);
        medicationRepository.delete(medication);
        auditService.log(userId, AuditAction.MEDICATION_DELETED, "medication", medicationId);
    }

    @Override
    @Transactional
    public IntakeDto recordIntake(UUID userId, UUID medicationId, IntakeRequest request) {
        Medication medication = find(userId, medicationId);
        MedicationIntake intake = new MedicationIntake();
        intake.setMedication(medication);
        intake.setUser(medication.getUser());
        intake.setScheduledAt(request.scheduledAt());
        intake.setStatus(request.status());
        if (request.status() == IntakeStatus.TAKEN) {
            intake.setTakenAt(request.takenAt() != null ? request.takenAt() : clock.instant());
        } else {
            intake.setTakenAt(null);
        }
        return mapper.toDto(intakeRepository.saveAndFlush(intake));
    }

    @Override
    @Transactional(readOnly = true)
    public List<IntakeDto> listIntakes(UUID userId, UUID medicationId, Instant from, Instant to) {
        find(userId, medicationId);
        return intakeRepository.findByMedicationIdAndScheduledAtBetweenOrderByScheduledAtDesc(medicationId, from, to)
                .stream().map(mapper::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public AdherenceDto adherence(UUID userId, int days) {
        int window = Math.min(Math.max(days, 1), 365);
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        LocalDate fromDate = today.minusDays(window - 1L);
        Instant from = fromDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusNanos(1);
        List<MedicationIntake> intakes = intakeRepository.findByUserIdAndScheduledAtBetween(userId, from, to);
        return calculateAdherence(intakes, fromDate, today);
    }

    /** Pure adherence computation over the inclusive date range (exposed for unit testing). */
    static AdherenceDto calculateAdherence(List<MedicationIntake> intakes, LocalDate fromDate, LocalDate toDate) {
        long taken = count(intakes, IntakeStatus.TAKEN);
        long missed = count(intakes, IntakeStatus.MISSED);
        long skipped = count(intakes, IntakeStatus.SKIPPED);

        Map<LocalDate, List<MedicationIntake>> byDay = intakes.stream()
                .collect(Collectors.groupingBy(i -> i.getScheduledAt().atZone(ZoneOffset.UTC).toLocalDate()));
        List<DailyAdherenceDto> daily = new ArrayList<>();
        for (LocalDate d = fromDate; !d.isAfter(toDate); d = d.plusDays(1)) {
            List<MedicationIntake> dayIntakes = byDay.getOrDefault(d, List.of());
            Double rate = dayIntakes.isEmpty() ? null : rate(count(dayIntakes, IntakeStatus.TAKEN), dayIntakes.size());
            daily.add(new DailyAdherenceDto(d, rate));
        }
        double overall = intakes.isEmpty() ? 0.0 : rate(taken, intakes.size());
        return new AdherenceDto(overall, taken, missed, skipped, daily);
    }

    private static long count(List<MedicationIntake> intakes, IntakeStatus status) {
        return intakes.stream().filter(i -> i.getStatus() == status).count();
    }

    private static double rate(long taken, long total) {
        return Math.round(taken * 1000.0 / total) / 10.0;
    }

    private void apply(Medication medication, MedicationRequest request) {
        LocalDate start = request.startDate() != null ? request.startDate()
                : medication.getStartDate() != null ? medication.getStartDate() : LocalDate.now(clock);
        if (request.endDate() != null && request.endDate().isBefore(start)) {
            throw new BadRequestException("endDate must not be before startDate");
        }
        medication.setName(request.name().trim());
        medication.setDosage(request.dosage().trim());
        medication.setFrequency(request.frequency());
        medication.setTimesOfDay(request.timesOfDay() != null
                ? request.timesOfDay().stream().map(String::trim).distinct().sorted().toList()
                : new ArrayList<>());
        medication.setStartDate(start);
        medication.setEndDate(request.endDate());
        medication.setInstructions(request.instructions());
        medication.setPrescribedBy(request.prescribedBy());
        medication.setActive(request.active() == null || request.active());
    }

    private Medication find(UUID userId, UUID medicationId) {
        return medicationRepository.findByIdAndUserId(medicationId, userId)
                .orElseThrow(() -> ResourceNotFoundException.of("Medication", medicationId));
    }
}
