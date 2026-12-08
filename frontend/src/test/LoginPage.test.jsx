import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import LoginPage from '../pages/LoginPage';
import { renderWithProviders } from './testUtils';

describe('LoginPage', () => {
  it('shows validation errors and does not call login when fields are empty/invalid', async () => {
    const login = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<LoginPage />, { auth: { isAuthenticated: false, login } });

    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(await screen.findByText('Email is required')).toBeInTheDocument();
    expect(screen.getByText('Password is required')).toBeInTheDocument();

    await user.type(screen.getByLabelText(/email/i), 'not-an-email');
    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(await screen.findByText('Enter a valid email address')).toBeInTheDocument();
    expect(login).not.toHaveBeenCalled();
  });

  it('calls login with credentials and navigates to the dashboard', async () => {
    const login = vi.fn().mockResolvedValue({ id: 'u1' });
    const user = userEvent.setup();
    renderWithProviders(
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/" element={<div>Dashboard home</div>} />
      </Routes>,
      { route: '/login', auth: { isAuthenticated: false, login } },
    );

    await user.type(screen.getByLabelText(/email/i), 'demo@healthai.com');
    await user.type(screen.getByLabelText(/^password/i), 'Password@123');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    await waitFor(() => expect(login).toHaveBeenCalledWith('demo@healthai.com', 'Password@123'));
    expect(await screen.findByText('Dashboard home')).toBeInTheDocument();
  });

  it('shows a friendly message on 401', async () => {
    const login = vi.fn().mockRejectedValue({ response: { status: 401, data: {} } });
    const user = userEvent.setup();
    renderWithProviders(<LoginPage />, { auth: { isAuthenticated: false, login } });

    await user.type(screen.getByLabelText(/email/i), 'demo@healthai.com');
    await user.type(screen.getByLabelText(/^password/i), 'wrong');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    expect(await screen.findByText('Invalid email or password.')).toBeInTheDocument();
  });
});
