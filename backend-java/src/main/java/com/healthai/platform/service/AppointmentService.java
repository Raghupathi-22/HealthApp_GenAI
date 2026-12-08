package com.healthai.platform.service;

import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.dto.AppointmentDto;
import com.healthai.platform.dto.CreateAppointmentRequest;
import com.healthai.platform.dto.RescheduleAppointmentRequest;
import com.healthai.platform.dto.SlotDto;
import com.healthai.platform.security.UserPrincipal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Appointment scheduling: 30-minute slot generation from doctor availability, booking with conflict
 * detection, cancellation and rescheduling.
 */
public interface AppointmentService {

    List<SlotDto> getSlots(UUID doctorId, LocalDate date);

    List<AppointmentDto> list(UserPrincipal principal, AppointmentStatus status);

    AppointmentDto book(UserPrincipal principal, CreateAppointmentRequest request);

    AppointmentDto cancel(UserPrincipal principal, UUID appointmentId);

    AppointmentDto reschedule(UserPrincipal principal, UUID appointmentId, RescheduleAppointmentRequest request);
}
