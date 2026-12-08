package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.Appointment;
import com.healthai.platform.dto.AppointmentDto;
import org.springframework.stereotype.Component;

/**
 * Maps {@link Appointment} entities to {@link AppointmentDto} including doctor name and specialty.
 */
@Component
public class AppointmentMapper {

    public AppointmentDto toDto(Appointment a) {
        return new AppointmentDto(a.getId(), a.getDoctor().getId(), a.getDoctor().getUser().getFullName(),
                a.getDoctor().getSpecialty(), a.getStartTime(), a.getEndTime(), a.getStatus(), a.getType(),
                a.getReason(), a.getNotes(), a.getCreatedAt());
    }
}
