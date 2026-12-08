// Grid of 30-minute time slots for a doctor on a given date. Unavailable slots are disabled.
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Typography } from '@mui/material';
import { doctorsApi } from '../../api/doctorsApi';
import { queryKeys } from '../../hooks/queryKeys';
import LoadingState from '../common/LoadingState';
import ErrorState from '../common/ErrorState';
import { formatTime } from '../../utils/formatters';
import dayjs from 'dayjs';

export default function SlotGrid({ doctorId, date, selected, onSelect }) {
  const slotsQuery = useQuery({
    queryKey: queryKeys.slots(doctorId, date),
    queryFn: () => doctorsApi.getSlots(doctorId, date),
    enabled: Boolean(doctorId && date),
  });

  if (!doctorId) return <Typography color="text.secondary">Select a doctor to see available times.</Typography>;
  if (slotsQuery.isLoading) return <LoadingState variant="skeleton" rows={2} />;
  if (slotsQuery.isError) return <ErrorState error={slotsQuery.error} onRetry={slotsQuery.refetch} />;

  const now = dayjs();
  const slots = (slotsQuery.data || []).map((s) => ({ ...s, past: dayjs(s.startTime).isBefore(now) }));
  if (!slots.length) return <Typography color="text.secondary">No slots on this date. Try another day.</Typography>;

  return (
    <Box
      role="group"
      aria-label="Available time slots"
      sx={{ display: 'grid', gridTemplateColumns: { xs: 'repeat(3, 1fr)', sm: 'repeat(4, 1fr)', lg: 'repeat(5, 1fr)' }, gap: 1 }}
    >
      {slots.map((s) => {
        const isSelected = selected === s.startTime;
        const disabled = !s.available || s.past;
        return (
          <Button
            key={s.startTime}
            size="small"
            variant={isSelected ? 'contained' : 'outlined'}
            disabled={disabled}
            onClick={() => onSelect(s)}
            aria-pressed={isSelected}
            aria-label={`${formatTime(s.startTime)}${disabled ? ' unavailable' : ''}`}
          >
            {formatTime(s.startTime)}
          </Button>
        );
      })}
    </Box>
  );
}
