// App-wide constants: API config, storage keys, enum values and display labels
// mirrored from the backend contract (CONTRACT.md).

export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api/v1';

export const STORAGE_KEYS = {
  ACCESS_TOKEN: 'healthai.accessToken',
  REFRESH_TOKEN: 'healthai.refreshToken',
  USER: 'healthai.user',
  THEME_MODE: 'healthai.themeMode',
};

export const ROLES = { PATIENT: 'PATIENT', DOCTOR: 'DOCTOR', ADMIN: 'ADMIN' };

export const REPORT_TYPES = [
  { value: 'LAB', label: 'Lab Result' },
  { value: 'IMAGING', label: 'Imaging' },
  { value: 'PRESCRIPTION', label: 'Prescription' },
  { value: 'DISCHARGE', label: 'Discharge Summary' },
  { value: 'OTHER', label: 'Other' },
];

export const REPORT_STATUS_COLORS = {
  UPLOADED: 'default',
  PROCESSING: 'info',
  INDEXED: 'success',
  FAILED: 'error',
};

export const ALLOWED_UPLOAD_TYPES = ['application/pdf', 'image/png', 'image/jpeg'];
export const MAX_UPLOAD_BYTES = 10 * 1024 * 1024;

export const APPOINTMENT_STATUS_COLORS = {
  SCHEDULED: 'primary',
  COMPLETED: 'success',
  CANCELLED: 'default',
  NO_SHOW: 'warning',
};

export const APPOINTMENT_TYPES = [
  { value: 'IN_PERSON', label: 'In person' },
  { value: 'VIDEO', label: 'Video consultation' },
];

export const SPECIALTIES = [
  'General Medicine',
  'Cardiology',
  'Dermatology',
  'Endocrinology',
  'Neurology',
  'Orthopedics',
  'Pediatrics',
  'Psychiatry',
  'Pulmonology',
  'Gastroenterology',
];

export const MEDICATION_FREQUENCIES = [
  { value: 'ONCE_DAILY', label: 'Once daily', defaultTimes: ['08:00'] },
  { value: 'TWICE_DAILY', label: 'Twice daily', defaultTimes: ['08:00', '20:00'] },
  { value: 'THRICE_DAILY', label: 'Three times daily', defaultTimes: ['08:00', '14:00', '20:00'] },
  { value: 'WEEKLY', label: 'Weekly', defaultTimes: ['08:00'] },
  { value: 'AS_NEEDED', label: 'As needed', defaultTimes: [] },
];

export const INTAKE_STATUS = { TAKEN: 'TAKEN', MISSED: 'MISSED', SKIPPED: 'SKIPPED' };

export const METRIC_TYPES = [
  { value: 'HEART_RATE', label: 'Heart Rate', unit: 'bpm' },
  { value: 'BLOOD_PRESSURE', label: 'Blood Pressure', unit: 'mmHg' },
  { value: 'BLOOD_GLUCOSE', label: 'Blood Glucose', unit: 'mg/dL' },
  { value: 'WEIGHT', label: 'Weight', unit: 'kg' },
  { value: 'SLEEP_HOURS', label: 'Sleep', unit: 'hours' },
  { value: 'STEPS', label: 'Steps', unit: 'steps' },
  { value: 'SPO2', label: 'SpO2', unit: '%' },
  { value: 'TEMPERATURE', label: 'Temperature', unit: '°C' },
];

export const METRIC_STATUS_COLORS = {
  NORMAL: 'success',
  WARNING: 'warning',
  CRITICAL: 'error',
};

export const RISK_LEVEL_COLORS = { LOW: 'success', MEDIUM: 'warning', HIGH: 'error' };

export const AGENT_LABELS = {
  symptom_agent: 'Symptom Checker',
  report_agent: 'Report Analyst',
  medication_agent: 'Medication Assistant',
  appointment_agent: 'Appointment Assistant',
  health_coach_agent: 'Health Coach',
  safety_guard: 'Safety Guard',
};

export const SUGGESTED_PROMPTS = [
  'Summarize my latest lab report',
  'I have a headache and mild fever, what should I do?',
  'What are the side effects of my current medications?',
  'Help me book an appointment with a cardiologist',
  'Give me tips to improve my sleep',
];

export const MEDICAL_DISCLAIMER =
  'HealthAI provides general health information only and is not a substitute for professional medical advice, diagnosis, or treatment. In an emergency, call your local emergency number immediately.';
