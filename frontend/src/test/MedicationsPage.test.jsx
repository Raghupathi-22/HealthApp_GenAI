import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import dayjs from 'dayjs';
import MedicationsPage from '../pages/MedicationsPage';
import { renderWithProviders } from './testUtils';
import { medicationsApi } from '../api/medicationsApi';

vi.mock('../api/medicationsApi', () => ({
  medicationsApi: {
    list: vi.fn(),
    getAdherence: vi.fn(),
    listIntakes: vi.fn(),
    logIntake: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    remove: vi.fn(),
  },
}));

const metformin = {
  id: 'm1',
  name: 'Metformin',
  dosage: '500 mg',
  frequency: 'TWICE_DAILY',
  timesOfDay: ['08:00', '20:00'],
  startDate: '2026-01-01',
  endDate: null,
  instructions: 'Take after meals',
  prescribedBy: 'Dr. Smith',
  active: true,
  createdAt: '2026-01-01T00:00:00Z',
};

describe('MedicationsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    medicationsApi.list.mockResolvedValue([metformin]);
    medicationsApi.getAdherence.mockResolvedValue({ adherenceRate: 85, taken: 17, missed: 2, skipped: 1, daily: [] });
    const morning = dayjs().hour(8).minute(0).second(0).millisecond(0).toISOString();
    medicationsApi.listIntakes.mockResolvedValue([{ id: 'i1', scheduledAt: morning, takenAt: morning, status: 'TAKEN' }]);
    medicationsApi.logIntake.mockResolvedValue({ id: 'i2', status: 'TAKEN' });
  });

  it('renders medications, adherence and today schedule from the API', async () => {
    renderWithProviders(<MedicationsPage />);

    expect(await screen.findByText('Take after meals')).toBeInTheDocument();
    expect(await screen.findByText('85%')).toBeInTheDocument();
    expect(screen.getByText('Taken 17')).toBeInTheDocument();
    // The 08:00 dose is already TAKEN, the 20:00 dose still offers actions.
    expect(await screen.findByText('TAKEN')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Take Metformin at 20:00' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Take Metformin at 08:00' })).not.toBeInTheDocument();
  });

  it('logs a TAKEN intake when clicking Take', async () => {
    const user = userEvent.setup();
    renderWithProviders(<MedicationsPage />);

    await user.click(await screen.findByRole('button', { name: 'Take Metformin at 20:00' }));

    await waitFor(() => expect(medicationsApi.logIntake).toHaveBeenCalledTimes(1));
    const [id, payload] = medicationsApi.logIntake.mock.calls[0];
    expect(id).toBe('m1');
    expect(payload.status).toBe('TAKEN');
    expect(dayjs(payload.scheduledAt).format('HH:mm')).toBe('20:00');
    expect(payload.takenAt).toBeTruthy();
  });
});
