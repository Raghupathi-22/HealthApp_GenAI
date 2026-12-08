// Create/Edit medication form (react-hook-form + zod). Times of day are edited as a
// dynamic list of <input type="time"> fields pre-filled from the chosen frequency.
import { useEffect } from 'react';
import { Controller, useFieldArray, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import dayjs from 'dayjs';
import {
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  Grid,
  IconButton,
  MenuItem,
  Stack,
  Switch,
  TextField,
  Typography,
  useMediaQuery,
} from '@mui/material';
import { useTheme } from '@mui/material/styles';
import AddIcon from '@mui/icons-material/Add';
import RemoveCircleOutlineIcon from '@mui/icons-material/RemoveCircleOutline';
import { MEDICATION_FREQUENCIES } from '../../utils/constants';

const schema = z
  .object({
    name: z.string().trim().min(1, 'Name is required').max(120),
    dosage: z.string().trim().min(1, 'Dosage is required').max(60),
    frequency: z.enum(['ONCE_DAILY', 'TWICE_DAILY', 'THRICE_DAILY', 'WEEKLY', 'AS_NEEDED']),
    timesOfDay: z.array(z.object({ time: z.string().regex(/^\d{2}:\d{2}$/, 'Use HH:mm') })),
    startDate: z.string().min(1, 'Start date is required'),
    endDate: z.string().optional(),
    instructions: z.string().max(500).optional(),
    prescribedBy: z.string().max(120).optional(),
    active: z.boolean(),
  })
  .refine((d) => !d.endDate || !dayjs(d.endDate).isBefore(dayjs(d.startDate)), {
    message: 'End date must be after start date',
    path: ['endDate'],
  });

function toFormValues(med) {
  return {
    name: med?.name || '',
    dosage: med?.dosage || '',
    frequency: med?.frequency || 'ONCE_DAILY',
    timesOfDay: (med?.timesOfDay || ['08:00']).map((t) => ({ time: String(t).slice(0, 5) })),
    startDate: med?.startDate || dayjs().format('YYYY-MM-DD'),
    endDate: med?.endDate || '',
    instructions: med?.instructions || '',
    prescribedBy: med?.prescribedBy || '',
    active: med?.active ?? true,
  };
}

export default function MedicationDialog({ open, medication, loading, onClose, onSubmit }) {
  const theme = useTheme();
  const fullScreen = useMediaQuery(theme.breakpoints.down('sm'));
  const isEdit = Boolean(medication?.id);

  const {
    control,
    register,
    handleSubmit,
    reset,
    setValue,
    formState: { errors },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toFormValues(medication) });
  const { fields, append, remove } = useFieldArray({ control, name: 'timesOfDay' });

  useEffect(() => {
    if (open) reset(toFormValues(medication));
  }, [open, medication, reset]);

  const submit = (values) =>
    onSubmit({
      ...values,
      timesOfDay: values.timesOfDay.map((t) => t.time),
      endDate: values.endDate || null,
      instructions: values.instructions || null,
      prescribedBy: values.prescribedBy || null,
    });

  return (
    <Dialog open={open} onClose={loading ? undefined : onClose} fullWidth maxWidth="sm" fullScreen={fullScreen} aria-labelledby="med-dialog-title">
      <DialogTitle id="med-dialog-title">{isEdit ? 'Edit medication' : 'Add medication'}</DialogTitle>
      <DialogContent dividers>
        <Grid container spacing={2} component="form" id="medication-form" onSubmit={handleSubmit(submit)} noValidate>
          <Grid item xs={12} sm={7}>
            <TextField label="Medication name" {...register('name')} error={Boolean(errors.name)} helperText={errors.name?.message} />
          </Grid>
          <Grid item xs={12} sm={5}>
            <TextField label="Dosage" placeholder="e.g. 500 mg" {...register('dosage')} error={Boolean(errors.dosage)} helperText={errors.dosage?.message} />
          </Grid>
          <Grid item xs={12} sm={6}>
            <Controller
              name="frequency"
              control={control}
              render={({ field }) => (
                <TextField
                  select
                  label="Frequency"
                  {...field}
                  onChange={(e) => {
                    field.onChange(e);
                    const preset = MEDICATION_FREQUENCIES.find((f) => f.value === e.target.value);
                    setValue('timesOfDay', (preset?.defaultTimes || []).map((time) => ({ time })));
                  }}
                >
                  {MEDICATION_FREQUENCIES.map((f) => (
                    <MenuItem key={f.value} value={f.value}>
                      {f.label}
                    </MenuItem>
                  ))}
                </TextField>
              )}
            />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="Prescribed by" {...register('prescribedBy')} />
          </Grid>
          <Grid item xs={12}>
            <Typography variant="subtitle2" gutterBottom>
              Times of day
            </Typography>
            <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', alignItems: 'center' }}>
              {fields.map((f, idx) => (
                <Stack key={f.id} direction="row" sx={{ alignItems: 'center' }}>
                  <TextField
                    type="time"
                    size="small"
                    sx={{ width: 130 }}
                    inputProps={{ 'aria-label': `Dose time ${idx + 1}` }}
                    {...register(`timesOfDay.${idx}.time`)}
                    error={Boolean(errors.timesOfDay?.[idx]?.time)}
                  />
                  <IconButton aria-label={`Remove dose time ${idx + 1}`} onClick={() => remove(idx)} size="small">
                    <RemoveCircleOutlineIcon fontSize="small" />
                  </IconButton>
                </Stack>
              ))}
              <Button size="small" startIcon={<AddIcon />} onClick={() => append({ time: '12:00' })}>
                Add time
              </Button>
            </Stack>
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="Start date" type="date" InputLabelProps={{ shrink: true }} {...register('startDate')} error={Boolean(errors.startDate)} helperText={errors.startDate?.message} />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="End date" type="date" InputLabelProps={{ shrink: true }} {...register('endDate')} error={Boolean(errors.endDate)} helperText={errors.endDate?.message || 'Optional'} />
          </Grid>
          <Grid item xs={12}>
            <TextField label="Instructions" multiline minRows={2} placeholder="e.g. Take after meals" {...register('instructions')} />
          </Grid>
          <Grid item xs={12}>
            <Controller
              name="active"
              control={control}
              render={({ field }) => (
                <FormControlLabel control={<Switch checked={field.value} onChange={(e) => field.onChange(e.target.checked)} />} label="Active" />
              )}
            />
          </Grid>
        </Grid>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={loading}>
          Cancel
        </Button>
        <Button type="submit" form="medication-form" variant="contained" disabled={loading}>
          {loading ? 'Saving…' : isEdit ? 'Save changes' : 'Add medication'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
