import { render, screen } from '@testing-library/react';
import { ThemeProvider } from '@mui/material/styles';
import FavoriteBorderIcon from '@mui/icons-material/FavoriteBorder';
import StatCard from '../components/common/StatCard';
import { createAppTheme } from '../theme/theme';

const renderCard = (props) =>
  render(
    <ThemeProvider theme={createAppTheme('light')}>
      <StatCard {...props} />
    </ThemeProvider>,
  );

describe('StatCard', () => {
  it('renders title, value and subtitle', () => {
    renderCard({ title: 'Active medications', value: 4, subtitle: '2 due today', icon: <FavoriteBorderIcon /> });
    expect(screen.getByText('Active medications')).toBeInTheDocument();
    expect(screen.getByTestId('stat-value')).toHaveTextContent('4');
    expect(screen.getByText('2 due today')).toBeInTheDocument();
  });

  it('hides the value while loading', () => {
    renderCard({ title: 'Reports', value: 9, loading: true });
    expect(screen.queryByTestId('stat-value')).not.toBeInTheDocument();
  });

  it('is exposed as an accessible button when clickable', () => {
    renderCard({ title: 'Reports', value: 9, onClick: () => {} });
    expect(screen.getByRole('button', { name: 'Reports: 9' })).toBeInTheDocument();
  });
});
