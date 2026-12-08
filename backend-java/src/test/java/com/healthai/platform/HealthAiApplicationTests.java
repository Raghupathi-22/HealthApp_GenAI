package com.healthai.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthai.platform.domain.entity.Doctor;
import com.healthai.platform.domain.entity.DoctorAvailability;
import com.healthai.platform.domain.entity.User;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.repository.DoctorRepository;
import com.healthai.platform.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full-context smoke test on H2 (PostgreSQL mode): exercises security, persistence, validation,
 * ownership and the AI-service fallback (the AI service is intentionally unreachable in the test profile).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HealthAiApplicationTests {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private DoctorRepository doctorRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    void publicEndpointsAreReachableAndProtectedOnesRequireToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"));
        mvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer garbage"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void patientJourneyWorksEndToEnd() throws Exception {
        String email = "patient-" + UUID.randomUUID() + "@healthai.com";
        JsonNode auth = json(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test Patient\",\"email\":\"" + email + "\",\"password\":\"Password@123\"}"))
                .andExpect(status().isCreated()).andReturn());
        String token = auth.get("accessToken").asText();
        String refresh = auth.get("refreshToken").asText();

        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("PATIENT"));

        // login + refresh rotation: the old refresh token cannot be reused
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"Password@123\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isUnauthorized());

        // medications + intakes + adherence
        JsonNode med = json(mvc.perform(post("/api/v1/medications").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Metformin\",\"dosage\":\"500 mg\",\"frequency\":\"TWICE_DAILY\",\"timesOfDay\":[\"20:00\",\"08:00\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.timesOfDay[0]").value("08:00"))
                .andExpect(jsonPath("$.active").value(true))
                .andReturn());
        mvc.perform(post("/api/v1/medications/" + med.get("id").asText() + "/intakes").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledAt\":\"" + LocalDate.now(ZoneOffset.UTC) + "T00:00:00\",\"status\":\"TAKEN\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/medications/adherence?days=7").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.adherenceRate").value(100.0))
                .andExpect(jsonPath("$.daily.length()").value(7));

        // health metrics + analytics
        mvc.perform(post("/api/v1/health-metrics").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metricType\":\"BLOOD_PRESSURE\",\"value\":128,\"secondaryValue\":82}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.unit").value("mmHg"));
        mvc.perform(get("/api/v1/analytics/trends?type=BLOOD_PRESSURE&days=30").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points.length()").value(1));
        mvc.perform(get("/api/v1/analytics/overview").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics[0].metricType").value("BLOOD_PRESSURE"))
                .andExpect(jsonPath("$.appointmentsByMonth.length()").value(6));

        // report upload (valid PDF signature) and validation of a fake file
        MockMultipartFile pdf = new MockMultipartFile("file", "lab.pdf", "application/pdf", "%PDF-1.4 test".getBytes());
        mvc.perform(multipart("/api/v1/reports").file(pdf).param("title", "Lab").param("reportType", "LAB")
                        .param("reportDate", "2025-01-15").header("Authorization", bearer(token)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("UPLOADED"))
                .andExpect(jsonPath("$.reportType").value("LAB"));
        MockMultipartFile fake = new MockMultipartFile("file", "evil.pdf", "application/pdf", "MZ-not-a-pdf".getBytes());
        mvc.perform(multipart("/api/v1/reports").file(fake).header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest());

        // chat falls back gracefully because the AI service is down in tests
        JsonNode session = json(mvc.perform(post("/api/v1/chat/sessions").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated()).andReturn());
        String sessionId = session.get("id").asText();
        mvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"What does my LDL mean?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ASSISTANT"))
                .andExpect(jsonPath("$.agent").value("fallback"));
        mvc.perform(get("/api/v1/chat/sessions/" + sessionId + "/messages").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].role").value("USER"));

        mvc.perform(get("/api/v1/dashboard/summary").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMedications").value(1))
                .andExpect(jsonPath("$.reportsCount").value(1))
                .andExpect(jsonPath("$.latestMetrics.length()").value(1));

        // admin-only endpoint is forbidden for patients
        mvc.perform(get("/api/v1/admin/audit-logs").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden());
    }

    @Test
    void appointmentBookingDetectsConflictsAndEnforcesOwnership() throws Exception {
        Doctor doctor = createDoctor();
        String alice = registerAndGetToken();
        String bob = registerAndGetToken();
        LocalDate tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        String start = tomorrow + "T10:00:00Z";

        mvc.perform(get("/api/v1/doctors/" + doctor.getId() + "/slots?date=" + tomorrow).header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(16));

        JsonNode appt = json(mvc.perform(post("/api/v1/appointments").header("Authorization", bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":\"" + doctor.getId() + "\",\"startTime\":\"" + start + "\",\"reason\":\"Checkup\",\"type\":\"VIDEO\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.doctorName").value("Dr. Test House"))
                .andReturn());

        mvc.perform(post("/api/v1/appointments").header("Authorization", bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":\"" + doctor.getId() + "\",\"startTime\":\"" + start + "\"}"))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/v1/doctors/" + doctor.getId() + "/slots?date=" + tomorrow).header("Authorization", bearer(bob)))
                .andExpect(jsonPath("$[2].available").value(false));

        String id = appt.get("id").asText();
        mvc.perform(patch("/api/v1/appointments/" + id + "/cancel").header("Authorization", bearer(bob)))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/appointments/" + id + "/reschedule").header("Authorization", bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startTime\":\"" + tomorrow + "T11:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startTime").value(tomorrow + "T11:00:00Z"));
        mvc.perform(patch("/api/v1/appointments/" + id + "/cancel").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/api/v1/appointments?status=CANCELLED").header("Authorization", bearer(alice)))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void adminCanReadAuditLogs() throws Exception {
        User admin = new User();
        admin.setEmail("admin-" + UUID.randomUUID() + "@healthai.com");
        admin.setFullName("Admin");
        admin.setRole(Role.ADMIN);
        admin.setPasswordHash(passwordEncoder.encode("Password@123"));
        userRepository.save(admin);
        String token = json(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + admin.getEmail() + "\",\"password\":\"Password@123\"}"))
                .andExpect(status().isOk()).andReturn()).get("accessToken").asText();

        MvcResult result = mvc.perform(get("/api/v1/admin/audit-logs?action=LOGIN_SUCCESS&size=5").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(5))
                .andReturn();
        assertThat(json(result).get("totalElements").asLong()).isGreaterThanOrEqualTo(1);
    }

    private Doctor createDoctor() {
        User user = new User();
        user.setEmail("doctor-" + UUID.randomUUID() + "@healthai.com");
        user.setFullName("Dr. Test House");
        user.setRole(Role.DOCTOR);
        user.setPasswordHash(passwordEncoder.encode("Password@123"));
        userRepository.save(user);
        Doctor doctor = new Doctor();
        doctor.setUser(user);
        doctor.setSpecialty("Diagnostics");
        doctor.setYearsExperience(20);
        doctor.setConsultationFee(new BigDecimal("100.00"));
        for (int day = 1; day <= 7; day++) {
            DoctorAvailability window = new DoctorAvailability();
            window.setDoctor(doctor);
            window.setDayOfWeek(day);
            window.setStartTime(LocalTime.of(9, 0));
            window.setEndTime(LocalTime.of(17, 0));
            doctor.getAvailability().add(window);
        }
        return doctorRepository.save(doctor);
    }

    private String registerAndGetToken() throws Exception {
        String email = "p-" + UUID.randomUUID() + "@healthai.com";
        return json(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Patient\",\"email\":\"" + email + "\",\"password\":\"Password@123\"}"))
                .andExpect(status().isCreated()).andReturn()).get("accessToken").asText();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
