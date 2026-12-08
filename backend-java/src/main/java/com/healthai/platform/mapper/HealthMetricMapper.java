package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.HealthMetric;
import com.healthai.platform.dto.HealthMetricDto;
import org.springframework.stereotype.Component;

/**
 * Maps {@link HealthMetric} entities to {@link HealthMetricDto}.
 */
@Component
public class HealthMetricMapper {

    public HealthMetricDto toDto(HealthMetric m) {
        return new HealthMetricDto(m.getId(), m.getMetricType(), m.getValue(), m.getSecondaryValue(), m.getUnit(),
                m.getRecordedAt(), m.getNotes(), m.getCreatedAt());
    }
}
