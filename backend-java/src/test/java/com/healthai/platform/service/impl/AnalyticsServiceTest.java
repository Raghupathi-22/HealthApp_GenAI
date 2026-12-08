package com.healthai.platform.service.impl;

import com.healthai.platform.domain.entity.HealthMetric;
import com.healthai.platform.domain.enums.MetricStatus;
import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.domain.enums.Trend;
import com.healthai.platform.dto.TrendDto;
import com.healthai.platform.dto.TrendPointDto;
import com.healthai.platform.repository.AppointmentRepository;
import com.healthai.platform.repository.HealthMetricRepository;
import com.healthai.platform.service.MedicationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for trend aggregation, trend direction and metric status classification in AnalyticsServiceImpl.
 */
@ExtendWith(MockitoExtension.class)
class AnalyticsServiceTest {

    @Mock private HealthMetricRepository metricRepository;
    @Mock private AppointmentRepository appointmentRepository;
    @Mock private MedicationService medicationService;

    @Test
    void trendDirectionComparesFirstAndSecondHalf() {
        assertThat(AnalyticsServiceImpl.computeTrend(List.of(100.0, 101.0, 110.0, 112.0))).isEqualTo(Trend.UP);
        assertThat(AnalyticsServiceImpl.computeTrend(List.of(80.0, 79.0, 74.0, 72.0))).isEqualTo(Trend.DOWN);
        assertThat(AnalyticsServiceImpl.computeTrend(List.of(72.0, 73.0, 72.5, 72.0))).isEqualTo(Trend.STABLE);
        assertThat(AnalyticsServiceImpl.computeTrend(List.of(72.0))).isEqualTo(Trend.STABLE);
        assertThat(AnalyticsServiceImpl.computeTrend(List.of())).isEqualTo(Trend.STABLE);
    }

    @Test
    void buildTrendAveragesReadingsPerDayAndComputesStatistics() {
        List<HealthMetric> readings = List.of(
                bp("2025-03-01T08:00:00Z", 120, 80),
                bp("2025-03-01T20:00:00Z", 130, 84),
                bp("2025-03-02T08:00:00Z", 135, 86),
                bp("2025-03-03T08:00:00Z", 140, 90));

        TrendDto trend = AnalyticsServiceImpl.buildTrend(MetricType.BLOOD_PRESSURE, readings);

        assertThat(trend.points()).extracting(TrendPointDto::date)
                .containsExactly(LocalDate.of(2025, 3, 1), LocalDate.of(2025, 3, 2), LocalDate.of(2025, 3, 3));
        assertThat(trend.points().get(0).value()).isEqualTo(125.0);
        assertThat(trend.points().get(0).secondaryValue()).isEqualTo(82.0);
        assertThat(trend.average()).isEqualTo(131.25);
        assertThat(trend.min()).isEqualTo(120.0);
        assertThat(trend.max()).isEqualTo(140.0);
        assertThat(trend.unit()).isEqualTo("mmHg");
        assertThat(trend.trend()).isEqualTo(Trend.UP);
    }

    @Test
    void emptyTrendUsesDefaultUnitAndIsStable() {
        TrendDto trend = AnalyticsServiceImpl.buildTrend(MetricType.HEART_RATE, List.of());

        assertThat(trend.points()).isEmpty();
        assertThat(trend.unit()).isEqualTo("bpm");
        assertThat(trend.average()).isNull();
        assertThat(trend.trend()).isEqualTo(Trend.STABLE);
    }

    @Test
    void trendsQueryStartsAtBeginningOfWindow() {
        Instant now = Instant.parse("2025-03-10T12:00:00Z");
        AnalyticsServiceImpl service = new AnalyticsServiceImpl(metricRepository, appointmentRepository,
                medicationService, Clock.fixed(now, ZoneOffset.UTC));
        UUID userId = UUID.randomUUID();
        when(metricRepository.findByUserIdAndMetricTypeAndRecordedAtBetweenOrderByRecordedAtAsc(
                eq(userId), eq(MetricType.WEIGHT), any(), any())).thenReturn(List.of());

        service.trends(userId, MetricType.WEIGHT, 30);

        verify(metricRepository).findByUserIdAndMetricTypeAndRecordedAtBetweenOrderByRecordedAtAsc(
                userId, MetricType.WEIGHT, Instant.parse("2025-02-09T00:00:00Z"), now);
    }

    @Test
    void bloodPressureStatusTakesWorseOfSystolicAndDiastolic() {
        assertThat(AnalyticsServiceImpl.evaluate(bp("2025-03-01T08:00:00Z", 118, 78))).isEqualTo(MetricStatus.NORMAL);
        assertThat(AnalyticsServiceImpl.evaluate(bp("2025-03-01T08:00:00Z", 118, 92))).isEqualTo(MetricStatus.WARNING);
        assertThat(AnalyticsServiceImpl.evaluate(bp("2025-03-01T08:00:00Z", 185, 80))).isEqualTo(MetricStatus.CRITICAL);
        assertThat(MetricType.SPO2.evaluate(93.0)).isEqualTo(MetricStatus.WARNING);
        assertThat(MetricType.HEART_RATE.evaluate(72.0)).isEqualTo(MetricStatus.NORMAL);
    }

    private static HealthMetric bp(String at, double systolic, double diastolic) {
        HealthMetric m = new HealthMetric();
        m.setMetricType(MetricType.BLOOD_PRESSURE);
        m.setValue(systolic);
        m.setSecondaryValue(diastolic);
        m.setUnit("mmHg");
        m.setRecordedAt(Instant.parse(at));
        return m;
    }
}
