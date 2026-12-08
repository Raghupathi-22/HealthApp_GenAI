package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.Doctor;
import com.healthai.platform.dto.DoctorDto;
import org.springframework.stereotype.Component;

/**
 * Maps {@link Doctor} entities (with their user) to {@link DoctorDto}.
 */
@Component
public class DoctorMapper {

    public DoctorDto toDto(Doctor doctor) {
        return new DoctorDto(doctor.getId(), doctor.getUser().getFullName(), doctor.getSpecialty(),
                doctor.getQualification(), doctor.getYearsExperience(), doctor.getConsultationFee(),
                doctor.getRating(), doctor.getBio());
    }
}
