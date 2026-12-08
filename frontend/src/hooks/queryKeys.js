// Centralised React Query keys so related caches can be invalidated consistently.
export const queryKeys = {
  me: ['me'],
  dashboard: ['dashboard', 'summary'],
  reports: ['reports'],
  reportAnalysis: (id) => ['reports', id, 'analysis'],
  doctors: (specialty) => ['doctors', specialty || 'all'],
  slots: (doctorId, date) => ['doctors', doctorId, 'slots', date],
  appointments: ['appointments'],
  medications: ['medications'],
  adherence: (days) => ['medications', 'adherence', days],
  intakes: (id, from, to) => ['medications', id, 'intakes', from, to],
  trends: (type, days) => ['analytics', 'trends', type, days],
  overview: ['analytics', 'overview'],
  metrics: (params) => ['health-metrics', params],
  chatSessions: ['chat', 'sessions'],
  chatMessages: (sessionId) => ['chat', 'sessions', sessionId, 'messages'],
};

export default queryKeys;
