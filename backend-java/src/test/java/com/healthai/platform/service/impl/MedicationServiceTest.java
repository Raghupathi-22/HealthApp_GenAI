package com.healthai.platform.service.impl;

import com.healthai.platform.audit.AuditService;
import com.healthai.platform.domain.entity.Medication;
import com.healthai.platform.domain.entity.MedicationIntake;
import com.healthai.platform.domain.entity.User;
import com.healthai.platform.domain.enums.IntakeStatus;
import com.healthai.platform.domain.enums.MedicationFrequency;
import com.healthai.platform.dto.AdherenceDto;
import com.healthai.platform.dto.DailyAdherenceDto;
import com.healthai.platform.dto.IntakeDto;
import com.healthai.platform.dto.IntakeRequest;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.MedicationMapper;
import com.healthai.platform.repository.MedicationIntakeRepository;
import com.healthai.platform.repository.MedicationRepository;
import com.healthai.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for adherence calculation and intake logging in MedicationServiceImpl.
 */
@ExtendWith(MockitoExtension.class)
class MedicationServiceTest {

    private static final Instant NOW = Instant.parse("2025-03-10T18:00:00Z");

    @Mock private MedicationRepository medicationRepository;
    @Mock private MedicationIntakeRepository intakeRepository;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;

    private MedicationServiceImpl service;
    private Medication medication;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new MedicationServiceImpl(medicationRepository, intakeRepository, userRepository,
                new MedicationMapper(), auditService, Clock.fixed(NOW, ZoneOffset.UTC));
        User user = new User();
        user.setId(userId);
        medication = new Medication();
        medication.setId(UUID.randomUUID());
        medication.setUser(user);
        medication.setName("Metformin");
        medication.setFrequency(MedicationFrequency.TWICE_DAILY);
    }

    @Test
    void adherenceIsTakenOverAllLoggedDosesWithDailyBreakdown() {
        List<MedicationIntake> intakes = List.of(
                intake("2025-03-08T08:00:00Z", IntakeStatus.TAKEN),
                intake("2025-03-08T20:00:00Z", IntakeStatus.MISSED),
                intake("2025-03-09T08:00:00Z", IntakeStatus.TAKEN),
                intake("2025-03-09T20:00:00Z", IntakeStatus.TAKEN),
                intake("2025-03-10T08:00:00Z", IntakeStatus.SKIPPED),
                intake("2025-03-10T09:00:00Z", IntakeStatus.TAKEN));

        AdherenceDto result = MedicationServiceImpl.calculateAdherence(intakes,
                LocalDate.of(2025, 3, 7), LocalDate.of(2025, 3, 10));

        assertThat(result.taken()).isEqualTo(4);
        assertThat(result.missed()).isEqualTo(1);
        assertThat(result.skipped()).isEqualTo(1);
        assertThat(result.adherenceRate()).isEqualTo(66.7);
        assertThat(result.daily()).extracting(DailyAdherenceDto::date).containsExactly(
                LocalDate.of(2025, 3, 7), LocalDate.of(2025, 3, 8), LocalDate.of(2025, 3, 9), LocalDate.of(2025, 3, 10));
        assertThat(result.daily()).extracting(DailyAdherenceDto::rate).containsExactly(null, 50.0, 100.0, 50.0);
    }

    @Test
    void adherenceWithoutDataIsZero() {
        AdherenceDto result = MedicationServiceImpl.calculateAdherence(List.of(),
                LocalDate.of(2025, 3, 10), LocalDate.of(2025, 3, 10));

        assertThat(result.adherenceRate()).isZero();
        assertThat(result.daily()).singleElement().extracting(DailyAdherenceDto::rate).isNull();
    }

    @Test
    void adherenceQueriesWholeDaysIncludingToday() {
        when(intakeRepository.findByUserIdAndScheduledAtBetween(any(), any(), any()))
                .thenReturn(List.of(intake("2025-03-10T08:00:00Z", IntakeStatus.TAKEN)));

        AdherenceDto result = service.adherence(userId, 7);

        verify(intakeRepository).findByUserIdAndScheduledAtBetween(userId,
                Instant.parse("2025-03-04T00:00:00Z"), Instant.parse("2025-03-10T23:59:59.999999999Z"));
        assertThat(result.daily()).hasSize(7);
        assertThat(result.adherenceRate()).isEqualTo(100.0);
    }

    @Test
    void takenIntakeWithoutTimestampDefaultsToNow() {
        when(medicationRepository.findByIdAndUserId(medication.getId(), userId)).thenReturn(Optional.of(medication));
        when(intakeRepository.saveAndFlush(any(MedicationIntake.class))).thenAnswer(inv -> inv.getArgument(0));

        IntakeDto dto = service.recordIntake(userId, medication.getId(),
                new IntakeRequest(Instant.parse("2025-03-10T08:00:00Z"), null, IntakeStatus.TAKEN));

        assertThat(dto.takenAt()).isEqualTo(NOW);
        assertThat(dto.medicationName()).isEqualTo("Metformin");
    }

    @Test
    void cannotLogIntakeForForeignMedication() {
        UUID foreignId = UUID.randomUUID();
        when(medicationRepository.findByIdAndUserId(foreignId, userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.recordIntake(userId, foreignId,
                new IntakeRequest(NOW, null, IntakeStatus.MISSED))).isInstanceOf(ResourceNotFoundException.class);
    }

    private MedicationIntake intake(String scheduledAt, IntakeStatus status) {
        MedicationIntake i = new MedicationIntake();
        i.setMedication(medication);
        i.setScheduledAt(Instant.parse(scheduledAt));
        i.setStatus(status);
        return i;
    }
}
