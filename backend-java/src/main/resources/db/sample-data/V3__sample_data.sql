-- =====================================================================
-- HealthAI Platform - V3 sample data (development / demo)
-- Logins (password for all accounts: Password@123):
--   demo@healthai.com  (PATIENT)
--   admin@healthai.com (ADMIN)
--   <doctor>@healthai.com (DOCTOR) e.g. sarah.johnson@healthai.com
-- The BCrypt hash below is a real $2a$10$ hash of "Password@123".
-- =====================================================================

-- ---------------------------------------------------------------------
-- Users
-- ---------------------------------------------------------------------
INSERT INTO users (id, email, password_hash, full_name, role, phone, date_of_birth, gender) VALUES
    ('a0000000-0000-0000-0000-000000000001', 'admin@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Platform Administrator', 'ADMIN',
     '+1-555-0100', DATE '1985-03-12', 'OTHER'),
    ('a0000000-0000-0000-0000-000000000002', 'demo@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Alex Morgan', 'PATIENT',
     '+1-555-0142', DATE '1988-07-24', 'MALE'),
    ('b0000000-0000-0000-0000-000000000001', 'sarah.johnson@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Dr. Sarah Johnson', 'DOCTOR',
     '+1-555-0201', DATE '1976-02-03', 'FEMALE'),
    ('b0000000-0000-0000-0000-000000000002', 'michael.chen@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Dr. Michael Chen', 'DOCTOR',
     '+1-555-0202', DATE '1980-11-19', 'MALE'),
    ('b0000000-0000-0000-0000-000000000003', 'priya.sharma@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Dr. Priya Sharma', 'DOCTOR',
     '+1-555-0203', DATE '1983-05-30', 'FEMALE'),
    ('b0000000-0000-0000-0000-000000000004', 'james.wilson@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Dr. James Wilson', 'DOCTOR',
     '+1-555-0204', DATE '1972-09-08', 'MALE'),
    ('b0000000-0000-0000-0000-000000000005', 'emily.rodriguez@healthai.com',
     '$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K', 'Dr. Emily Rodriguez', 'DOCTOR',
     '+1-555-0205', DATE '1986-12-14', 'FEMALE');

INSERT INTO patient_profiles (user_id, blood_group, height_cm, allergies, chronic_conditions, emergency_contact) VALUES
    ('a0000000-0000-0000-0000-000000000002', 'O+', 178.00, 'Penicillin',
     'Type 2 diabetes (diagnosed 2021); Stage 1 hypertension', 'Jamie Morgan (spouse) +1-555-0199');

-- ---------------------------------------------------------------------
-- Doctors + availability (Mon-Fri 09:00-17:00)
-- ---------------------------------------------------------------------
INSERT INTO doctors (id, user_id, specialty, qualification, years_experience, consultation_fee, rating, bio) VALUES
    ('d0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000001', 'Cardiology',
     'MD, FACC', 18, 150.00, 4.9, 'Board-certified cardiologist focused on preventive cardiology and hypertension management.'),
    ('d0000000-0000-0000-0000-000000000002', 'b0000000-0000-0000-0000-000000000002', 'Endocrinology',
     'MD, PhD', 14, 140.00, 4.8, 'Endocrinologist specialising in diabetes care, thyroid disorders and metabolic health.'),
    ('d0000000-0000-0000-0000-000000000003', 'b0000000-0000-0000-0000-000000000003', 'General Medicine',
     'MBBS, MD (Internal Medicine)', 11, 90.00, 4.7, 'Primary care physician providing holistic adult care and chronic disease follow-up.'),
    ('d0000000-0000-0000-0000-000000000004', 'b0000000-0000-0000-0000-000000000004', 'Dermatology',
     'MD, FAAD', 22, 120.00, 4.6, 'Dermatologist with expertise in skin cancer screening and chronic skin conditions.'),
    ('d0000000-0000-0000-0000-000000000005', 'b0000000-0000-0000-0000-000000000005', 'Neurology',
     'MD, DM (Neurology)', 9, 160.00, 4.8, 'Neurologist treating migraine, epilepsy and sleep disorders.');

INSERT INTO doctor_availability (doctor_id, day_of_week, start_time, end_time)
SELECT d.id, dow, TIME '09:00', TIME '17:00'
FROM doctors d
CROSS JOIN generate_series(1, 5) AS dow;

-- ---------------------------------------------------------------------
-- Appointments for the demo patient (upcoming ones land on weekdays)
-- ---------------------------------------------------------------------
WITH base AS (
    SELECT (CURRENT_DATE + 3) AS d1, (CURRENT_DATE + 8) AS d2
), days AS (
    SELECT d1 + CASE EXTRACT(ISODOW FROM d1)::int WHEN 6 THEN 2 WHEN 7 THEN 1 ELSE 0 END AS up1,
           d2 + CASE EXTRACT(ISODOW FROM d2)::int WHEN 6 THEN 2 WHEN 7 THEN 1 ELSE 0 END AS up2
    FROM base
)
INSERT INTO appointments (patient_id, doctor_id, start_time, end_time, status, type, reason, notes)
SELECT 'a0000000-0000-0000-0000-000000000002'::uuid, 'd0000000-0000-0000-0000-000000000001'::uuid,
       (up1 + TIME '10:00') AT TIME ZONE 'UTC', (up1 + TIME '10:30') AT TIME ZONE 'UTC',
       'SCHEDULED', 'VIDEO', 'Blood pressure follow-up', NULL
FROM days
UNION ALL
SELECT 'a0000000-0000-0000-0000-000000000002'::uuid, 'd0000000-0000-0000-0000-000000000002'::uuid,
       (up2 + TIME '14:30') AT TIME ZONE 'UTC', (up2 + TIME '15:00') AT TIME ZONE 'UTC',
       'SCHEDULED', 'IN_PERSON', 'Quarterly diabetes review (HbA1c)', NULL
FROM days;

INSERT INTO appointments (patient_id, doctor_id, start_time, end_time, status, type, reason, notes) VALUES
    ('a0000000-0000-0000-0000-000000000002', 'd0000000-0000-0000-0000-000000000003',
     ((CURRENT_DATE - 20) + TIME '11:00') AT TIME ZONE 'UTC', ((CURRENT_DATE - 20) + TIME '11:30') AT TIME ZONE 'UTC',
     'COMPLETED', 'IN_PERSON', 'Annual physical examination',
     'Vitals stable. Continue current medication. Ordered CBC and lipid panel.'),
    ('a0000000-0000-0000-0000-000000000002', 'd0000000-0000-0000-0000-000000000004',
     ((CURRENT_DATE - 45) + TIME '09:30') AT TIME ZONE 'UTC', ((CURRENT_DATE - 45) + TIME '10:00') AT TIME ZONE 'UTC',
     'CANCELLED', 'VIDEO', 'Skin rash consultation', NULL),
    ('a0000000-0000-0000-0000-000000000002', 'd0000000-0000-0000-0000-000000000002',
     ((CURRENT_DATE - 75) + TIME '15:00') AT TIME ZONE 'UTC', ((CURRENT_DATE - 75) + TIME '15:30') AT TIME ZONE 'UTC',
     'COMPLETED', 'IN_PERSON', 'Diabetes management review',
     'HbA1c 7.1%. Metformin dose maintained. Diet counselling provided.'),
    ('a0000000-0000-0000-0000-000000000002', 'd0000000-0000-0000-0000-000000000005',
     ((CURRENT_DATE - 110) + TIME '13:00') AT TIME ZONE 'UTC', ((CURRENT_DATE - 110) + TIME '13:30') AT TIME ZONE 'UTC',
     'NO_SHOW', 'VIDEO', 'Recurring headaches', NULL);

-- ---------------------------------------------------------------------
-- Medications
-- ---------------------------------------------------------------------
INSERT INTO medications (id, user_id, name, dosage, frequency, times_of_day, start_date, end_date, instructions, prescribed_by, active) VALUES
    ('c0000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000002', 'Metformin', '500 mg',
     'TWICE_DAILY', '["08:00", "20:00"]'::jsonb, CURRENT_DATE - 400, NULL,
     'Take with meals to reduce stomach upset.', 'Dr. Michael Chen', TRUE),
    ('c0000000-0000-0000-0000-000000000002', 'a0000000-0000-0000-0000-000000000002', 'Lisinopril', '10 mg',
     'ONCE_DAILY', '["09:00"]'::jsonb, CURRENT_DATE - 200, NULL,
     'Take in the morning. Monitor blood pressure weekly.', 'Dr. Sarah Johnson', TRUE),
    ('c0000000-0000-0000-0000-000000000003', 'a0000000-0000-0000-0000-000000000002', 'Atorvastatin', '20 mg',
     'ONCE_DAILY', '["21:00"]'::jsonb, CURRENT_DATE - 120, NULL,
     'Take at bedtime. Avoid grapefruit juice.', 'Dr. Priya Sharma', TRUE),
    ('c0000000-0000-0000-0000-000000000004', 'a0000000-0000-0000-0000-000000000002', 'Vitamin D3', '50000 IU',
     'WEEKLY', '["10:00"]'::jsonb, CURRENT_DATE - 150, CURRENT_DATE - 60,
     'Take with a fatty meal.', 'Dr. Priya Sharma', FALSE);

-- Intake log for the last 14 days of every active medication (deterministic mix of TAKEN / MISSED / SKIPPED)
INSERT INTO medication_intakes (medication_id, user_id, scheduled_at, taken_at, status)
SELECT m.id,
       m.user_id,
       sched.ts,
       CASE WHEN st.status = 'TAKEN' THEN sched.ts + INTERVAL '12 minutes' END,
       st.status
FROM medications m
CROSS JOIN generate_series(1, 14) AS day_offset
CROSS JOIN LATERAL jsonb_array_elements_text(m.times_of_day) AS tod(t)
CROSS JOIN LATERAL (SELECT ((CURRENT_DATE - day_offset) + tod.t::time) AT TIME ZONE 'UTC' AS ts) AS sched
CROSS JOIN LATERAL (
    SELECT CASE
               WHEN (day_offset * 7 + ascii(m.name) + length(tod.t) * 3) % 11 = 0 THEN 'MISSED'
               WHEN (day_offset * 5 + ascii(m.name)) % 17 = 0 THEN 'SKIPPED'
               ELSE 'TAKEN'
           END AS status
) AS st
WHERE m.active = TRUE;

-- ---------------------------------------------------------------------
-- 30 days of health metrics for the demo patient (one reading per day per type)
-- ---------------------------------------------------------------------
INSERT INTO health_metrics (user_id, metric_type, value, secondary_value, unit, recorded_at, notes)
SELECT 'a0000000-0000-0000-0000-000000000002'::uuid, m.metric_type, m.value, m.secondary_value, m.unit,
       ((CURRENT_DATE - g.d) + m.at_time) AT TIME ZONE 'UTC', NULL
FROM generate_series(0, 29) AS g(d)
CROSS JOIN LATERAL (VALUES
    ('HEART_RATE',     round((72 + 6 * sin(g.d / 3.0))::numeric, 0)::double precision,            NULL::double precision,                                          'bpm',   TIME '07:30'),
    ('BLOOD_PRESSURE', round((124 + 7 * sin(g.d / 4.0) + g.d * 0.25)::numeric, 0)::double precision, round((81 + 4 * cos(g.d / 4.0))::numeric, 0)::double precision, 'mmHg',  TIME '07:35'),
    ('BLOOD_GLUCOSE',  round((108 + 14 * sin(g.d / 2.5))::numeric, 0)::double precision,           NULL::double precision,                                          'mg/dL', TIME '07:40'),
    ('WEIGHT',         round((78.2 + g.d * 0.06)::numeric, 1)::double precision,                   NULL::double precision,                                          'kg',    TIME '07:45'),
    ('SLEEP_HOURS',    round((7.1 + 1.1 * sin(g.d / 2.0))::numeric, 1)::double precision,          NULL::double precision,                                          'hours', TIME '06:30'),
    ('STEPS',          round((7600 + 2400 * sin(g.d / 1.7))::numeric, 0)::double precision,        NULL::double precision,                                          'steps', TIME '21:30'),
    ('SPO2',           round((97 + sin(g.d::double precision))::numeric, 0)::double precision,     NULL::double precision,                                          '%',     TIME '07:50'),
    ('TEMPERATURE',    round((36.7 + 0.3 * sin(g.d / 3.0))::numeric, 1)::double precision,         NULL::double precision,                                          '°C',    TIME '07:55')
) AS m(metric_type, value, secondary_value, unit, at_time);

-- ---------------------------------------------------------------------
-- Medical report + AI analysis
-- ---------------------------------------------------------------------
INSERT INTO medical_reports (id, user_id, title, report_type, file_name, content_type, file_size, storage_key, status, report_date, uploaded_at) VALUES
    ('f0000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000002', 'Complete Blood Count & Lipid Panel',
     'LAB', 'cbc-lipid-panel.pdf', 'application/pdf', 184320,
     'reports/a0000000-0000-0000-0000-000000000002/f0000000-0000-0000-0000-000000000001-cbc-lipid-panel.pdf',
     'INDEXED', CURRENT_DATE - 18, now() - INTERVAL '18 days');

INSERT INTO report_analyses (report_id, summary, findings, abnormal_values, recommendations, risk_level) VALUES
    ('f0000000-0000-0000-0000-000000000001',
     'Blood counts are within normal limits. LDL cholesterol and fasting glucose are mildly elevated, consistent with known type 2 diabetes and dyslipidaemia.',
     '["Hemoglobin 14.6 g/dL (normal)", "White cell count 6.8 x10^9/L (normal)", "Platelets 245 x10^9/L (normal)", "LDL cholesterol mildly elevated", "Fasting glucose above target"]'::jsonb,
     '[{"name": "LDL Cholesterol", "value": "142 mg/dL", "referenceRange": "< 100 mg/dL", "severity": "MEDIUM"},
       {"name": "Fasting Glucose", "value": "126 mg/dL", "referenceRange": "70-99 mg/dL", "severity": "MEDIUM"},
       {"name": "HbA1c", "value": "6.9 %", "referenceRange": "< 5.7 %", "severity": "LOW"}]'::jsonb,
     '["Continue Atorvastatin and recheck lipid panel in 3 months", "Discuss glucose targets with your endocrinologist", "Aim for 150 minutes of moderate exercise per week"]'::jsonb,
     'MEDIUM');

-- ---------------------------------------------------------------------
-- Chat session with the AI assistant
-- ---------------------------------------------------------------------
INSERT INTO chat_sessions (id, user_id, title, created_at, updated_at) VALUES
    ('e0000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000002', 'Understanding my lab results',
     now() - INTERVAL '2 days', now() - INTERVAL '2 days');

INSERT INTO chat_messages (session_id, role, content, agent, sources, created_at, updated_at) VALUES
    ('e0000000-0000-0000-0000-000000000001', 'USER', 'Is my LDL cholesterol level something to worry about?', NULL, '[]'::jsonb,
     now() - INTERVAL '2 days', now() - INTERVAL '2 days'),
    ('e0000000-0000-0000-0000-000000000001', 'ASSISTANT',
     'Your latest report shows LDL cholesterol of 142 mg/dL, above the recommended target of < 100 mg/dL for people with diabetes. Continuing Atorvastatin, a heart-healthy diet and regular exercise usually helps. Please review the result with your doctor.' || E'\n\n' ||
     'Disclaimer: This information is for educational purposes only and is not a substitute for professional medical advice.',
     'report_agent',
     '[{"documentId": "f0000000-0000-0000-0000-000000000001", "title": "Complete Blood Count & Lipid Panel", "page": 1, "snippet": "LDL Cholesterol 142 mg/dL (ref < 100 mg/dL)", "score": 0.91}]'::jsonb,
     now() - INTERVAL '2 days' + INTERVAL '5 seconds', now() - INTERVAL '2 days' + INTERVAL '5 seconds');

-- ---------------------------------------------------------------------
-- Audit trail seed
-- ---------------------------------------------------------------------
INSERT INTO audit_logs (user_id, action, entity_type, entity_id, details, ip_address, user_agent) VALUES
    ('a0000000-0000-0000-0000-000000000001', 'SYSTEM_SEED', 'database', 'V3__sample_data',
     '{"description": "Sample data loaded"}'::jsonb, '127.0.0.1', 'flyway');
