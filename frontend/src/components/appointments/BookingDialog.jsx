// Confirms a booking: shows doctor/time and collects visit type + reason.
import { useState } from 'react';
import {
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  FormLabel,
  Radio,
  RadioGroup,
  Stack,
  TextField,
  Typography,
} from '@mui/material';
import { APPOINTMENT_TYPES } from '../../utils/constants';
import { formatCurrency, formatDateTime } from '../../utils/formatters';

export default function BookingDialog({ open, doctor, slot, loading, onClose, onConfirm }) {
  const [type, setType] = useState('IN_PERSON');
  const [reason, setReason] = useState('');
  const [touched, setTouched] = useState(false);
  const reasonError = touched && reason.trim().length < 3 ? 'Please describe the reason (min 3 characters)' : '';

  const handleConfirm = () => {
    setTouched(true);
    if (reason.trim().length < 3) return;
    onConfirm({ type, reason: reason.trim() });
  };

  const handleClose = () => {
    setReason('');
    setTouched(false);
    setType('IN_PERSON');
    onClose();
  };

  return (
    <Dialog open={open} onClose={loading ? undefined : handleClose} fullWidth maxWidth="sm" aria-labelledby="booking-title">
      <DialogTitle id="booking-title">Confirm appointment</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          <div>
            <Typography variant="subtitle1">{doctor?.fullName}</Typography>
            <Typography variant="body2" color="text.secondary">
              {doctor?.specialty} · {doctor?.qualification} · Fee {formatCurrency(doctor?.consultationFee)}
            </Typography>
            <Typography sx={{ mt: 1 }}>{slot ? formatDateTime(slot.startTime) : ''}</Typography>
          </div>
          <div>
            <FormLabel id="visit-type-label">Visit type</FormLabel>
            <RadioGroup row aria-labelledby="visit-type-label" value={type} onChange={(e) => setType(e.target.value)}>
              {APPOINTMENT_TYPES.map((t) => (
                <FormControlLabel key={t.value} value={t.value} control={<Radio />} label={t.label} />
              ))}
            </RadioGroup>
          </div>
          <TextField
            label="Reason for visit"
            multiline
            minRows={3}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            onBlur={() => setTouched(true)}
            error={Boolean(reasonError)}
            helperText={reasonError || 'Briefly describe your symptoms or purpose of the visit'}
            inputProps={{ maxLength: 500 }}
          />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={handleClose} disabled={loading}>
          Cancel
        </Button>
        <Button variant="contained" onClick={handleConfirm} disabled={loading}>
          {loading ? 'Booking…' : 'Book appointment'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
