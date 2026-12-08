// Medications page: medication list with CRUD, today's dose schedule with Take/Skip actions,
// and 30-day adherence progress + chart.
import { useMemo, useState } from 'react';
import dayjs from 'dayjs';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Box,
  Button,
  Card,
  CardContent,
  CardHeader,
  Chip,
  Grid,
  IconButton,
  LinearProgress,
  List,
  ListItem,
  ListItemText,
  Stack,
  Tooltip,
  Typography,
} from '@mui/material';
import { useTheme } from '@mui/material/styles';
import AddIcon from '@mui/icons-material/Add';
import EditOutlinedIcon from '@mui/icons-material/EditOutlined';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import CheckIcon from '@mui/icons-material/Check';
import SkipNextIcon from '@mui/icons-material/SkipNext';
import MedicationOutlinedIcon from '@mui/icons-material/MedicationOutlined';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip as ChartTooltip, XAxis, YAxis } from 'recharts';
import { medicationsApi } from '../api/medicationsApi';
import PageHeader from '../components/common/PageHeader';
import LoadingState from '../components/common/LoadingState';
import EmptyState from '../components/common/EmptyState';
import ErrorState from '../components/common/ErrorState';
import ConfirmDialog from '../components/common/ConfirmDialog';
import MedicationDialog from '../components/medications/MedicationDialog';
import { queryKeys } from '../hooks/queryKeys';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { INTAKE_STATUS, MEDICATION_FREQUENCIES } from '../utils/constants';
import { formatDate, formatPercent } from '../utils/formatters';

const INTAKE_COLORS = { TAKEN: 'success', SKIPPED: 'default', MISSED: 'error' };

/** Builds today's dose list from active medications' timesOfDay + already logged intakes. */
function buildTodaySchedule(medications, intakesByMed) {
  const today = dayjs();
  return medications
    .filter((m) => m.active && m.frequency !== 'AS_NEEDED')
    .flatMap((m) =>
      (m.timesOfDay || []).map((time) => {
        const [h, min] = String(time).split(':').map(Number);
        const scheduled = today.hour(h).minute(min).second(0).millisecond(0);
        const intake = (intakesByMed[m.id] || []).find((i) => dayjs(i.scheduledAt).format('HH:mm') === scheduled.format('HH:mm'));
        return { key: `${m.id}-${time}`, medication: m, time: String(time).slice(0, 5), scheduled, intake };
      }),
    )
    .sort((a, b) => a.scheduled.valueOf() - b.scheduled.valueOf());
}

export default function MedicationsPage() {
  useDocumentTitle('Medications');
  const theme = useTheme();
  const queryClient = useQueryClient();
  const notify = useNotify();
  const [dialog, setDialog] = useState({ open: false, medication: null });
  const [toDelete, setToDelete] = useState(null);

  const from = dayjs().startOf('day').toISOString();
  const to = dayjs().endOf('day').toISOString();

  const medsQuery = useQuery({ queryKey: queryKeys.medications, queryFn: () => medicationsApi.list() });
  const adherenceQuery = useQuery({ queryKey: queryKeys.adherence(30), queryFn: () => medicationsApi.getAdherence(30) });
  const medications = useMemo(() => medsQuery.data || [], [medsQuery.data]);
  const activeMeds = medications.filter((m) => m.active && m.frequency !== 'AS_NEEDED');

  const intakeQueries = useQueries({
    queries: activeMeds.map((m) => ({
      queryKey: queryKeys.intakes(m.id, from.slice(0, 10), to.slice(0, 10)),
      queryFn: () => medicationsApi.listIntakes(m.id, from, to),
    })),
  });
  const intakesByMed = {};
  activeMeds.forEach((m, i) => {
    intakesByMed[m.id] = intakeQueries[i]?.data || [];
  });
  const schedule = buildTodaySchedule(medications, intakesByMed);

  const invalidateAll = () => {
    queryClient.invalidateQueries({ queryKey: queryKeys.medications });
    queryClient.invalidateQueries({ queryKey: queryKeys.dashboard });
  };

  const saveMutation = useMutation({
    mutationFn: (payload) =>
      dialog.medication?.id ? medicationsApi.update(dialog.medication.id, payload) : medicationsApi.create(payload),
    onSuccess: () => {
      notify.success(dialog.medication?.id ? 'Medication updated' : 'Medication added');
      setDialog({ open: false, medication: null });
      invalidateAll();
    },
    onError: (err) => notify.error(err),
  });

  const deleteMutation = useMutation({
    mutationFn: (id) => medicationsApi.remove(id),
    onSuccess: () => {
      notify.success('Medication removed');
      setToDelete(null);
      invalidateAll();
    },
    onError: (err) => notify.error(err),
  });

  const intakeMutation = useMutation({
    mutationFn: ({ medicationId, scheduledAt, status }) =>
      medicationsApi.logIntake(medicationId, {
        scheduledAt,
        takenAt: status === INTAKE_STATUS.TAKEN ? new Date().toISOString() : null,
        status,
      }),
    onSuccess: (_, vars) => {
      notify.success(vars.status === INTAKE_STATUS.TAKEN ? 'Dose marked as taken' : 'Dose skipped');
      invalidateAll();
    },
    onError: (err) => notify.error(err),
  });

  const adherence = adherenceQuery.data;
  const rate = adherence?.adherenceRate ?? 0;
  const freqLabel = (v) => MEDICATION_FREQUENCIES.find((f) => f.value === v)?.label || v;

  return (
    <Box>
      <PageHeader
        title="Medications"
        subtitle="Track prescriptions, doses and adherence."
        actions={
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setDialog({ open: true, medication: null })}>
            Add medication
          </Button>
        }
      />

      <Grid container spacing={2.5}>
        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Today's schedule" subheader={formatDate(new Date(), 'dddd, MMM D')} titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              {medsQuery.isLoading ? (
                <LoadingState variant="skeleton" />
              ) : schedule.length === 0 ? (
                <EmptyState compact title="No doses scheduled today" />
              ) : (
                <List aria-label="Today's doses" disablePadding>
                  {schedule.map((dose) => (
                    <ListItem key={dose.key} divider disableGutters sx={{ gap: 1, flexWrap: 'wrap' }}>
                      <Chip label={dose.time} size="small" variant="outlined" sx={{ minWidth: 64 }} />
                      <ListItemText primary={dose.medication.name} secondary={dose.medication.dosage} sx={{ minWidth: 120 }} />
                      {dose.intake ? (
                        <Chip size="small" label={dose.intake.status} color={INTAKE_COLORS[dose.intake.status]} />
                      ) : (
                        <Stack direction="row" spacing={1}>
                          <Button
                            size="small"
                            variant="contained"
                            color="success"
                            startIcon={<CheckIcon />}
                            disabled={intakeMutation.isPending}
                            aria-label={`Take ${dose.medication.name} at ${dose.time}`}
                            onClick={() =>
                              intakeMutation.mutate({ medicationId: dose.medication.id, scheduledAt: dose.scheduled.toISOString(), status: INTAKE_STATUS.TAKEN })
                            }
                          >
                            Take
                          </Button>
                          <Button
                            size="small"
                            startIcon={<SkipNextIcon />}
                            disabled={intakeMutation.isPending}
                            aria-label={`Skip ${dose.medication.name} at ${dose.time}`}
                            onClick={() =>
                              intakeMutation.mutate({ medicationId: dose.medication.id, scheduledAt: dose.scheduled.toISOString(), status: INTAKE_STATUS.SKIPPED })
                            }
                          >
                            Skip
                          </Button>
                        </Stack>
                      )}
                    </ListItem>
                  ))}
                </List>
              )}
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Adherence" subheader="Last 30 days" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
                <Box sx={{ flexGrow: 1 }}>
                  <LinearProgress
                    variant="determinate"
                    value={Math.min(100, rate)}
                    color={rate >= 80 ? 'success' : rate >= 50 ? 'warning' : 'error'}
                    aria-label="Adherence rate"
                  />
                </Box>
                <Typography variant="h5">{formatPercent(rate)}</Typography>
              </Stack>
              <Stack direction="row" spacing={1} sx={{ mt: 1.5 }}>
                <Chip size="small" color="success" label={`Taken ${adherence?.taken ?? 0}`} />
                <Chip size="small" label={`Skipped ${adherence?.skipped ?? 0}`} />
                <Chip size="small" color="error" label={`Missed ${adherence?.missed ?? 0}`} />
              </Stack>
              <Box sx={{ height: 200, mt: 2 }} role="img" aria-label="Daily adherence over the last 30 days">
                {adherence?.daily?.length ? (
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={adherence.daily}>
                      <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
                      <XAxis dataKey="date" tickFormatter={(d) => formatDate(d, 'MMM D')} fontSize={11} stroke={theme.palette.text.secondary} />
                      <YAxis domain={[0, 100]} fontSize={11} stroke={theme.palette.text.secondary} unit="%" />
                      <ChartTooltip labelFormatter={(d) => formatDate(d)} formatter={(v) => [`${Number(v).toFixed(0)}%`, 'Adherence']} />
                      <Bar dataKey="rate" fill={theme.palette.secondary.main} radius={[4, 4, 0, 0]} />
                    </BarChart>
                  </ResponsiveContainer>
                ) : (
                  <Typography variant="body2" color="text.secondary">
                    No adherence data yet.
                  </Typography>
                )}
              </Box>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12}>
          <Card>
            <CardHeader title="All medications" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              {medsQuery.isLoading && <LoadingState variant="skeleton" />}
              {medsQuery.isError && <ErrorState error={medsQuery.error} onRetry={medsQuery.refetch} />}
              {medsQuery.isSuccess && medications.length === 0 && (
                <EmptyState
                  icon={MedicationOutlinedIcon}
                  title="No medications yet"
                  description="Add your prescriptions to get reminders and adherence tracking."
                  actionLabel="Add medication"
                  onAction={() => setDialog({ open: true, medication: null })}
                />
              )}
              <Grid container spacing={2}>
                {medications.map((m) => (
                  <Grid item xs={12} sm={6} lg={4} key={m.id}>
                    <Card variant="outlined" sx={{ height: '100%' }}>
                      <CardContent>
                        <Stack direction="row" sx={{ alignItems: 'flex-start' }}>
                          <Box sx={{ flexGrow: 1, minWidth: 0 }}>
                            <Typography variant="subtitle1" noWrap>
                              {m.name}
                            </Typography>
                            <Typography variant="body2" color="text.secondary">
                              {m.dosage} · {freqLabel(m.frequency)}
                            </Typography>
                          </Box>
                          <Tooltip title="Edit">
                            <IconButton aria-label={`Edit ${m.name}`} onClick={() => setDialog({ open: true, medication: m })} size="small">
                              <EditOutlinedIcon fontSize="small" />
                            </IconButton>
                          </Tooltip>
                          <Tooltip title="Delete">
                            <IconButton aria-label={`Delete ${m.name}`} onClick={() => setToDelete(m)} size="small">
                              <DeleteOutlineIcon fontSize="small" />
                            </IconButton>
                          </Tooltip>
                        </Stack>
                        <Stack direction="row" spacing={0.5} useFlexGap sx={{ mt: 1, flexWrap: 'wrap' }}>
                          <Chip size="small" label={m.active ? 'Active' : 'Inactive'} color={m.active ? 'success' : 'default'} />
                          {(m.timesOfDay || []).map((t) => (
                            <Chip key={t} size="small" variant="outlined" label={String(t).slice(0, 5)} />
                          ))}
                        </Stack>
                        {m.instructions && (
                          <Typography variant="body2" sx={{ mt: 1 }}>
                            {m.instructions}
                          </Typography>
                        )}
                        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
                          {formatDate(m.startDate)} – {m.endDate ? formatDate(m.endDate) : 'ongoing'}
                          {m.prescribedBy ? ` · ${m.prescribedBy}` : ''}
                        </Typography>
                      </CardContent>
                    </Card>
                  </Grid>
                ))}
              </Grid>
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      <MedicationDialog
        open={dialog.open}
        medication={dialog.medication}
        loading={saveMutation.isPending}
        onClose={() => setDialog({ open: false, medication: null })}
        onSubmit={(payload) => saveMutation.mutate(payload)}
      />

      <ConfirmDialog
        open={Boolean(toDelete)}
        title="Delete medication?"
        message={`${toDelete?.name || ''} and its intake history will be removed.`}
        confirmLabel="Delete"
        loading={deleteMutation.isPending}
        onConfirm={() => deleteMutation.mutate(toDelete.id)}
        onClose={() => setToDelete(null)}
      />
    </Box>
  );
}
