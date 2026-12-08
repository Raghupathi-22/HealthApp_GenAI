-- =====================================================================
-- HealthAI Platform - V2 indexes
-- Supports ownership-scoped lookups and time-range queries used by the API.
-- =====================================================================

CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_expires ON refresh_tokens (expires_at);

CREATE INDEX idx_doctors_specialty ON doctors (lower(specialty));
CREATE INDEX idx_doctor_availability_doctor_day ON doctor_availability (doctor_id, day_of_week);

CREATE INDEX idx_appointments_patient_start ON appointments (patient_id, start_time);
CREATE INDEX idx_appointments_doctor_start ON appointments (doctor_id, start_time);
CREATE INDEX idx_appointments_status ON appointments (status);
-- A doctor can never have two active bookings starting at the same instant (race-condition guard).
CREATE UNIQUE INDEX uk_appointments_doctor_slot_active
    ON appointments (doctor_id, start_time) WHERE status = 'SCHEDULED';

CREATE INDEX idx_medical_reports_user_uploaded ON medical_reports (user_id, uploaded_at DESC);
CREATE INDEX idx_medical_reports_status ON medical_reports (status);

CREATE INDEX idx_medications_user_active ON medications (user_id, active);
CREATE INDEX idx_medication_intakes_medication_sched ON medication_intakes (medication_id, scheduled_at);
CREATE INDEX idx_medication_intakes_user_sched ON medication_intakes (user_id, scheduled_at);

CREATE INDEX idx_health_metrics_user_type_recorded ON health_metrics (user_id, metric_type, recorded_at DESC);

CREATE INDEX idx_chat_sessions_user_updated ON chat_sessions (user_id, updated_at DESC);
CREATE INDEX idx_chat_messages_session_created ON chat_messages (session_id, created_at);

CREATE INDEX idx_audit_logs_user_created ON audit_logs (user_id, created_at DESC);
CREATE INDEX idx_audit_logs_action_created ON audit_logs (action, created_at DESC);
