package com.healthai.platform.service.impl;

import com.healthai.platform.domain.entity.HealthMetric;
import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.dto.HealthMetricDto;
import com.healthai.platform.dto.HealthMetricRequest;
import com.healthai.platform.exception.BadRequestException;
import com.healthai.platform.mapper.HealthMetricMapper;
import com.healthai.platform.repository.HealthMetricRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.util.TimeRange;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Records and queries the user's health metric readings. Units default per metric type;
 * blood pressure requires both systolic ({@code value}) and diastolic ({@code secondaryValue}).
 */
@Service
@RequiredArgsConstructor
public class HealthMetricService {

    private final HealthMetricRepository repository;
    private final UserRepository userRepository;
    private final HealthMetricMapper mapper;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<HealthMetricDto> list(UUID userId, MetricType type, TimeRange range) {
        return repository.search(userId, type, range.from(), range.to()).stream().map(mapper::toDto).toList();
    }

    @Transactional
    public HealthMetricDto create(UUID userId, HealthMetricRequest request) {
        if (request.metricType() == MetricType.BLOOD_PRESSURE && request.secondaryValue() == null) {
            throw new BadRequestException("Blood pressure requires secondaryValue (diastolic)");
        }
        HealthMetric metric = new HealthMetric();
        metric.setUser(userRepository.getReferenceById(userId));
        metric.setMetricType(request.metricType());
        metric.setValue(request.value());
        metric.setSecondaryValue(request.secondaryValue());
        metric.setUnit(request.unit() == null || request.unit().isBlank()
                ? request.metricType().getDefaultUnit() : request.unit().trim());
        metric.setRecordedAt(request.recordedAt() != null ? request.recordedAt() : clock.instant());
        metric.setNotes(request.notes());
        return mapper.toDto(repository.saveAndFlush(metric));
    }
}
