// "Log a reading" dialog for health metrics. Blood pressure asks for systolic + diastolic
// (sent as value + secondaryValue per the API contract).
import { useEffect } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import dayjs from 'dayjs';
import { Button, Dialog, DialogActions, DialogContent, DialogTitle, Grid, MenuItem, TextField } from '@mui/material';
import { METRIC_TYPES } from '../../utils/constants';
import { metricUnit } from '../../utils/formatters';

const schema = z
  .object({
    metricType: z.string().min(1),
    value: z.coerce.number({ invalid_type_error: 'Enter a number' }).positive('Must be greater than 0'),
    secondaryValue: z.union([z.literal(''), z.coerce.number().positive('Must be greater than 0')]).optional(),
    recordedAt: z.string().min(1, 'Date/time is required'),
    notes: z.string().max(300).optional(),
  })
  .refine((d) => d.metricType !== 'BLOOD_PRESSURE' || (d.secondaryValue !== '' && d.secondaryValue !== undefined), {
    message: 'Diastolic is required',
    path: ['secondaryValue'],
  });

const defaults = (metricType) => ({
  metricType: metricType || 'HEART_RATE',
  value: '',
  secondaryValue: '',
  recordedAt: dayjs().format('YYYY-MM-DDTHH:mm'),
  notes: '',
});

export default function LogMetricDialog({ open, defaultType, loading, onClose, onSubmit }) {
  const {
    control,
    register,
    handleSubmit,
    reset,
    watch,
    formState: { errors },
  } = useForm({ resolver: zodResolver(schema), defaultValues: defaults(defaultType) });
  const type = watch('metricType');
  const isBP = type === 'BLOOD_PRESSURE';

  useEffect(() => {
    if (open) reset(defaults(defaultType));
  }, [open, defaultType, reset]);

  const submit = (v) =>
    onSubmit({
      metricType: v.metricType,
      value: v.value,
      secondaryValue: isBP ? Number(v.secondaryValue) : null,
      unit: metricUnit(v.metricType),
      recordedAt: dayjs(v.recordedAt).toISOString(),
      notes: v.notes || null,
    });

  return (
    <Dialog open={open} onClose={loading ? undefined : onClose} fullWidth maxWidth="xs" aria-labelledby="log-metric-title">
      <DialogTitle id="log-metric-title">Log a health reading</DialogTitle>
      <DialogContent dividers>
        <Grid container spacing={2} component="form" id="log-metric-form" onSubmit={handleSubmit(submit)} noValidate>
          <Grid item xs={12}>
            <Controller
              name="metricType"
              control={control}
              render={({ field }) => (
                <TextField select label="Metric" {...field}>
                  {METRIC_TYPES.map((m) => (
                    <MenuItem key={m.value} value={m.value}>
                      {m.label} ({m.unit})
                    </MenuItem>
                  ))}
                </TextField>
              )}
            />
          </Grid>
          <Grid item xs={isBP ? 6 : 12}>
            <TextField
              label={isBP ? 'Systolic' : `Value (${metricUnit(type)})`}
              type="number"
              inputProps={{ step: 'any', min: 0 }}
              {...register('value')}
              error={Boolean(errors.value)}
              helperText={errors.value?.message}
            />
          </Grid>
          {isBP && (
            <Grid item xs={6}>
              <TextField
                label="Diastolic"
                type="number"
                inputProps={{ step: 'any', min: 0 }}
                {...register('secondaryValue')}
                error={Boolean(errors.secondaryValue)}
                helperText={errors.secondaryValue?.message}
              />
            </Grid>
          )}
          <Grid item xs={12}>
            <TextField
              label="Recorded at"
              type="datetime-local"
              InputLabelProps={{ shrink: true }}
              {...register('recordedAt')}
              error={Boolean(errors.recordedAt)}
              helperText={errors.recordedAt?.message}
            />
          </Grid>
          <Grid item xs={12}>
            <TextField label="Notes" multiline minRows={2} {...register('notes')} />
          </Grid>
        </Grid>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={loading}>
          Cancel
        </Button>
        <Button type="submit" form="log-metric-form" variant="contained" disabled={loading}>
          {loading ? 'Saving…' : 'Save reading'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
