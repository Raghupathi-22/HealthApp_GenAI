// Lets the user pick a new date + slot for an existing appointment.
import { useState } from 'react';
import dayjs from 'dayjs';
import { Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography } from '@mui/material';
import SlotGrid from './SlotGrid';
import { formatDateTime } from '../../utils/formatters';

export default function RescheduleDialog({ open, appointment, loading, onClose, onConfirm }) {
  const [date, setDate] = useState(dayjs().add(1, 'day').format('YYYY-MM-DD'));
  const [slot, setSlot] = useState(null);

  return (
    <Dialog open={open} onClose={loading ? undefined : onClose} fullWidth maxWidth="sm" aria-labelledby="reschedule-title">
      <DialogTitle id="reschedule-title">Reschedule appointment</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          <Typography variant="body2" color="text.secondary">
            {appointment?.doctorName} · currently {formatDateTime(appointment?.startTime)}
          </Typography>
          <TextField
            label="New date"
            type="date"
            value={date}
            onChange={(e) => {
              setDate(e.target.value);
              setSlot(null);
            }}
            InputLabelProps={{ shrink: true }}
            inputProps={{ min: dayjs().format('YYYY-MM-DD') }}
          />
          <SlotGrid doctorId={appointment?.doctorId} date={date} selected={slot?.startTime} onSelect={setSlot} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={loading}>
          Close
        </Button>
        <Button variant="contained" disabled={!slot || loading} onClick={() => onConfirm(slot.startTime)}>
          {loading ? 'Saving…' : 'Confirm new time'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
