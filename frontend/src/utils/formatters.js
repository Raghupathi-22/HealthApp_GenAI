// Pure formatting helpers (dates, sizes, currency, labels, error messages).
// Kept framework-free so they are trivial to unit test.
import dayjs from 'dayjs';
import relativeTime from 'dayjs/plugin/relativeTime';
import { METRIC_TYPES } from './constants';

dayjs.extend(relativeTime);

export function formatDate(value, pattern = 'MMM D, YYYY') {
  if (!value) return '—';
  const d = dayjs(value);
  return d.isValid() ? d.format(pattern) : '—';
}

export function formatDateTime(value) {
  return formatDate(value, 'MMM D, YYYY h:mm A');
}

export function formatTime(value) {
  return formatDate(value, 'h:mm A');
}

export function formatRelative(value) {
  if (!value) return '';
  const d = dayjs(value);
  return d.isValid() ? d.fromNow() : '';
}

/** Converts a byte count to a human readable string, e.g. 1536 -> "1.5 KB". */
export function formatFileSize(bytes) {
  if (bytes === null || bytes === undefined || Number.isNaN(Number(bytes))) return '—';
  const n = Number(bytes);
  if (n < 1024) return `${n} B`;
  const units = ['KB', 'MB', 'GB'];
  let size = n / 1024;
  let i = 0;
  while (size >= 1024 && i < units.length - 1) {
    size /= 1024;
    i += 1;
  }
  return `${size.toFixed(1)} ${units[i]}`;
}

export function formatCurrency(amount, currency = 'USD') {
  if (amount === null || amount === undefined) return '—';
  return new Intl.NumberFormat('en-US', { style: 'currency', currency }).format(amount);
}

export function formatPercent(value, digits = 0) {
  if (value === null || value === undefined || Number.isNaN(Number(value))) return '—';
  return `${Number(value).toFixed(digits)}%`;
}

/** "BLOOD_PRESSURE" -> "Blood Pressure" */
export function humanize(value) {
  if (!value) return '';
  return String(value)
    .toLowerCase()
    .split('_')
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
}

export function metricLabel(type) {
  return METRIC_TYPES.find((m) => m.value === type)?.label || humanize(type);
}

export function metricUnit(type) {
  return METRIC_TYPES.find((m) => m.value === type)?.unit || '';
}

/** Formats a metric reading; blood pressure is shown as "systolic/diastolic". */
export function formatMetricValue(metricType, value, secondaryValue) {
  if (value === null || value === undefined) return '—';
  if (metricType === 'BLOOD_PRESSURE' && secondaryValue !== null && secondaryValue !== undefined) {
    return `${Math.round(value)}/${Math.round(secondaryValue)}`;
  }
  const num = Number(value);
  return Number.isInteger(num) ? String(num) : num.toFixed(1);
}

export function initials(name) {
  if (!name) return '?';
  return name
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase())
    .join('');
}

/** Extracts a user-friendly message from an axios error carrying an RFC 7807 ProblemDetail body. */
export function getErrorMessage(error, fallback = 'Something went wrong. Please try again.') {
  const data = error?.response?.data;
  if (data) {
    if (Array.isArray(data.errors) && data.errors.length) {
      const first = data.errors[0];
      if (typeof first === 'string') return first;
      if (first?.message) return first.field ? `${first.field}: ${first.message}` : first.message;
    }
    if (data.errors && typeof data.errors === 'object' && !Array.isArray(data.errors)) {
      const [field, msg] = Object.entries(data.errors)[0] || [];
      if (field) return `${field}: ${msg}`;
    }
    if (data.detail) return data.detail;
    if (data.title) return data.title;
    if (typeof data === 'string') return data;
  }
  if (error?.message === 'Network Error') return 'Unable to reach the server. Check your connection.';
  return error?.message || fallback;
}
