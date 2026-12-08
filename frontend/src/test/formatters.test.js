import { formatFileSize, formatMetricValue, formatPercent, getErrorMessage, humanize, initials } from '../utils/formatters';

describe('formatters', () => {
  it('formatFileSize converts bytes to readable units', () => {
    expect(formatFileSize(512)).toBe('512 B');
    expect(formatFileSize(1536)).toBe('1.5 KB');
    expect(formatFileSize(10 * 1024 * 1024)).toBe('10.0 MB');
    expect(formatFileSize(null)).toBe('—');
  });

  it('formatMetricValue renders blood pressure as systolic/diastolic', () => {
    expect(formatMetricValue('BLOOD_PRESSURE', 120.4, 79.6)).toBe('120/80');
    expect(formatMetricValue('WEIGHT', 72.456)).toBe('72.5');
    expect(formatMetricValue('STEPS', 8000)).toBe('8000');
    expect(formatMetricValue('HEART_RATE', null)).toBe('—');
  });

  it('humanize, initials and formatPercent', () => {
    expect(humanize('BLOOD_PRESSURE')).toBe('Blood Pressure');
    expect(initials('Jane Mary Doe')).toBe('JM');
    expect(formatPercent(87.456, 1)).toBe('87.5%');
  });

  it('getErrorMessage reads RFC 7807 ProblemDetail', () => {
    expect(getErrorMessage({ response: { data: { title: 'Bad Request', detail: 'Email already used' } } })).toBe(
      'Email already used',
    );
    expect(
      getErrorMessage({ response: { data: { detail: 'Validation failed', errors: [{ field: 'email', message: 'must be valid' }] } } }),
    ).toBe('email: must be valid');
    expect(getErrorMessage({ message: 'Network Error' })).toMatch(/unable to reach/i);
  });
});
