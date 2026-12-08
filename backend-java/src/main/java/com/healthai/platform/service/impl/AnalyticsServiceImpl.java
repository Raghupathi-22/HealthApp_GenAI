package com.healthai.platform.service.impl;

import com.healthai.platform.domain.entity.Appointment;
import com.healthai.platform.domain.entity.HealthMetric;
import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.domain.enums.MetricStatus;
import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.domain.enums.Trend;
import com.healthai.platform.dto.AnalyticsOverviewDto;
import com.healthai.platform.dto.MetricSummaryDto;
import com.healthai.platform.dto.MonthCountDto;
import com.healthai.platform.dto.TrendDto;
import com.healthai.platform.dto.TrendPointDto;
import com.healthai.platform.repository.AppointmentRepository;
import com.healthai.platform.repository.HealthMetricRepository;
import com.healthai.platform.service.AnalyticsService;
import com.healthai.platform.service.MedicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Default {@link AnalyticsService}. Trends aggregate readings into daily averages (UTC) and compare the mean of
 * the first half of the period with the second half: a change above {@value #TREND_THRESHOLD_PERCENT}% is UP,
 * below minus that is DOWN, otherwise STABLE.
 */
@Service
@RequiredArgsConstructor
public class AnalyticsServiceImpl implements AnalyticsService {

    static final double TREND_THRESHOLD_PERCENT = 3.0;
    private static final int MONTHS_IN_OVERVIEW = 6;

    private final HealthMetricRepository metricRepository;
    private final AppointmentRepository appointmentRepository;
    private final MedicationService medicationService;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public TrendDto trends(UUID userId, MetricType type, int days) {
        int window = Math.min(Math.max(days, 1), 365);
        Instant now = clock.instant();
        Instant from = LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(window - 1L).atStartOfDay(ZoneOffset.UTC).toInstant();
        List<HealthMetric> readings =
                metricRepository.findByUserIdAndMetricTypeAndRecordedAtBetweenOrderByRecordedAtAsc(userId, type, from, now);
        return buildTrend(type, readings);
    }

    /** Pure trend computation (exposed for unit testing). */
    static TrendDto buildTrend(MetricType type, List<HealthMetric> readings) {
        String unit = readings.isEmpty() ? type.getDefaultUnit() : readings.get(readings.size() - 1).getUnit();
        Map<LocalDate, List<HealthMetric>> byDay = readings.stream().collect(Collectors.groupingBy(
                m -> m.getRecordedAt().atZone(ZoneOffset.UTC).toLocalDate(), TreeMap::new, Collectors.toList()));

        List<TrendPointDto> points = new ArrayList<>();
        byDay.forEach((date, list) -> points.add(new TrendPointDto(date,
                round(average(list.stream().map(HealthMetric::getValue).toList())),
                round(average(list.stream().map(HealthMetric::getSecondaryValue).filter(Objects::nonNull).toList())))));

        if (readings.isEmpty()) {
            return new TrendDto(type, unit, points, null, null, null, Trend.STABLE);
        }
        DoubleSummaryStatistics stats = readings.stream().mapToDouble(HealthMetric::getValue).summaryStatistics();
        Trend trend = computeTrend(points.stream().map(TrendPointDto::value).toList());
        return new TrendDto(type, unit, points, round(stats.getAverage()), round(stats.getMin()), round(stats.getMax()), trend);
    }

    /** Compares the mean of the first half with the mean of the second half of the (chronological) values. */
    static Trend computeTrend(List<Double> values) {
        if (values.size() < 2) {
            return Trend.STABLE;
        }
        int half = values.size() / 2;
        double first = values.subList(0, half).stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double second = values.subList(values.size() - half, values.size()).stream().mapToDouble(Double::doubleValue).average().orElse(0);
        if (first == 0) {
            return second > 0 ? Trend.UP : Trend.STABLE;
        }
        double changePercent = (second - first) / Math.abs(first) * 100.0;
        if (changePercent > TREND_THRESHOLD_PERCENT) {
            return Trend.UP;
        }
        if (changePercent < -TREND_THRESHOLD_PERCENT) {
            return Trend.DOWN;
        }
        return Trend.STABLE;
    }

    @Override
    @Transactional(readOnly = true)
    public AnalyticsOverviewDto overview(UUID userId) {
        Instant now = clock.instant();
        Map<MetricType, HealthMetric> latest = new LinkedHashMap<>();
        metricRepository.findLatestPerType(userId).forEach(m -> latest.putIfAbsent(m.getMetricType(), m));

        Map<MetricType, Double> avg7d = metricRepository.search(userId, null, now.minus(7, ChronoUnit.DAYS), now).stream()
                .collect(Collectors.groupingBy(HealthMetric::getMetricType, Collectors.averagingDouble(HealthMetric::getValue)));

        List<MetricSummaryDto> metrics = latest.values().stream()
                .sorted(Comparator.comparing(HealthMetric::getMetricType))
                .map(m -> new MetricSummaryDto(m.getMetricType(), m.getValue(), round(avg7d.get(m.getMetricType())),
                        m.getUnit(), evaluate(m)))
                .toList();

        double adherence = medicationService.adherence(userId, 30).adherenceRate();
        return new AnalyticsOverviewDto(metrics, adherence, appointmentsByMonth(userId, now));
    }

    /** Classifies a reading; blood pressure takes the worse of systolic and diastolic status. */
    static MetricStatus evaluate(HealthMetric metric) {
        MetricStatus primary = metric.getMetricType().evaluate(metric.getValue());
        if (metric.getMetricType() != MetricType.BLOOD_PRESSURE || metric.getSecondaryValue() == null) {
            return primary;
        }
        double diastolic = metric.getSecondaryValue();
        MetricStatus secondary = diastolic >= 60 && diastolic <= 84 ? MetricStatus.NORMAL
                : diastolic >= 50 && diastolic <= 99 ? MetricStatus.WARNING : MetricStatus.CRITICAL;
        return primary.ordinal() >= secondary.ordinal() ? primary : secondary;
    }

    private List<MonthCountDto> appointmentsByMonth(UUID userId, Instant now) {
        YearMonth current = YearMonth.from(now.atZone(ZoneOffset.UTC));
        YearMonth first = current.minusMonths(MONTHS_IN_OVERVIEW - 1L);
        Instant from = first.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Map<YearMonth, Long> counts = appointmentRepository.findByPatientIdAndStartTimeGreaterThanEqual(userId, from).stream()
                .filter(a -> a.getStatus() != AppointmentStatus.CANCELLED)
                .map(Appointment::getStartTime)
                .collect(Collectors.groupingBy(t -> YearMonth.from(t.atZone(ZoneOffset.UTC)), Collectors.counting()));
        List<MonthCountDto> result = new ArrayList<>();
        for (YearMonth m = first; !m.isAfter(current); m = m.plusMonths(1)) {
            result.add(new MonthCountDto(m.toString(), counts.getOrDefault(m, 0L)));
        }
        return result;
    }

    private static Double average(List<Double> values) {
        return values.isEmpty() ? null : values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    private static Double round(Double value) {
        return value == null ? null : Math.round(value * 100.0) / 100.0;
    }
}
