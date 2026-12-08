package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.Medication;
import com.healthai.platform.domain.entity.MedicationIntake;
import com.healthai.platform.dto.IntakeDto;
import com.healthai.platform.dto.MedicationDto;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Maps medications and intake records to API DTOs.
 */
@Component
public class MedicationMapper {

    public MedicationDto toDto(Medication m) {
        return new MedicationDto(m.getId(), m.getName(), m.getDosage(), m.getFrequency(),
                m.getTimesOfDay() != null ? m.getTimesOfDay() : List.of(), m.getStartDate(), m.getEndDate(),
                m.getInstructions(), m.getPrescribedBy(), m.isActive(), m.getCreatedAt());
    }

    public IntakeDto toDto(MedicationIntake i) {
        return new IntakeDto(i.getId(), i.getMedication().getId(), i.getMedication().getName(), i.getScheduledAt(),
                i.getTakenAt(), i.getStatus(), i.getCreatedAt());
    }
}
